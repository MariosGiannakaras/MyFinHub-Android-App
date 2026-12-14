package app.myfinhub.android.app

import app.myfinhub.android.core.data.accountBalances
import app.myfinhub.android.core.data.categoryTotalsBetween
import app.myfinhub.android.core.data.flowBetween
import app.myfinhub.android.core.data.CanonicalAccount
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.canonicalOperationalMonthlyFlow
import app.myfinhub.android.core.data.canonicalFixture
import app.myfinhub.android.core.data.DeactivateCanonicalCard
import app.myfinhub.android.feature.home.HomePrimaryRole
import app.myfinhub.android.feature.money.canonicalCreditOutstanding
import app.myfinhub.android.feature.money.canonicalNetPosition
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.reduceActivity
import app.myfinhub.android.feature.activity.selectOverviewMonth
import app.myfinhub.android.feature.activity.ActivityFilter
import app.myfinhub.android.feature.activity.legacyHistoryLabel
import app.myfinhub.android.feature.activity.webLedgerDisplayTitle
import app.myfinhub.android.feature.activity.webLedgerCategoryLabel
import app.myfinhub.android.feature.activity.webNoteParts
import app.myfinhub.android.feature.activity.nativeLedgerDisplayTitle
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalProductProjectionTest {
    @Test
    fun canonicalDisplayDatesPreserveGreekFormatAndUnparseableSource() {
        val greekFormatter = java.time.format.DateTimeFormatter.ofPattern(
            "d MMM", java.util.Locale.forLanguageTag("el-GR"),
        )
        for (day in listOf(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 9, 2), LocalDate.of(2026, 12, 31))) {
            val expected = day.format(greekFormatter)
            assertEquals(expected, formatCanonicalProductDate(day.toString()))
            assertEquals(expected, formatCanonicalProductDate(day.toString() + "T12:00:00Z"))
        }
        assertEquals("historical-invalid-date", formatCanonicalProductDate("historical-invalid-date"))
        assertEquals("", formatCanonicalProductDate(""))
    }

    @Test
    fun homePrimaryRolesKeepPhysicalRowsAndDoNotCountDuplicateLedgerKeyTwice() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[
              {"id":"duplicate","name":"Daily cash","kind":"cash","cashRole":"daily"},
              {"id":"duplicate","name":"Reserve cash","kind":"cash","cashRole":"reserve"},
              {"id":"duplicate","name":"Payroll","kind":"bank","bankAccountCategory":"payroll"},
              {"id":"save","name":"Savings","kind":"savings"}
            ],"snapshots":[{"date":"2026-10-01","balances":{"duplicate":100,"save":500}}]},
            "state":{}}
        """.trimIndent()).jsonObject)
        val original = document.raw
        val projection = projectCanonicalProduct(document, LocalDate.of(2026, 10, 14))
        val home = projection.homeState
        assertEquals(listOf("duplicate", "duplicate", "save", "duplicate"), home.accounts.map { it.id })
        assertEquals(listOf(HomePrimaryRole.CASH, HomePrimaryRole.PAYROLL, HomePrimaryRole.SAVINGS, null),
            home.accounts.map { it.primaryRole })
        assertEquals(3, home.accountSourceIdCounts?.get("duplicate"))
        assertEquals(100.0, home.liquidTotal, 0.0)
        assertTrue(home.accounts.last().balanceTrend.isEmpty())
        assertEquals(4, projection.moneyState.accounts.size)
        assertEquals(original, document.raw)
    }

    @Test
    fun nativeHistoricalActivityEditOnlyOffersGloballyUniqueNonCreditAccountIdentity() {
        fun account(id: String, kind: String) = CanonicalAccount(
            id = id, name = id, shortName = null, kind = kind, excludeFromAvailable = false,
        )
        val eligible = canonicalEditableActivityAccounts(listOf(
            account("normal", "bank"),
            account("duplicate", "cash"), account("duplicate", "savings"),
            account("collision", "bank"), account("collision", "credit"),
            account("", "cash"), account("credit-only", "credit"),
        ))
        assertEquals(listOf("normal"), eligible.map { it.id })
    }

    @Test
    fun malformedCanonicalCardLastFourDoesNotLeakIntoMoneyOrActivityProjection() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}]},
             "state":{"cards":[
                 {"id":"pan-import","kind":"credit","nickname":"Sensitive",
                  "last4":"4242424242424242","active":true},
                 {"id":"good-import","kind":"credit","nickname":"Valid",
                  "last4":"1881","active":true}
             ],"events":[
                 {"id":"purchase-import","kind":"card_purchase","cardId":"pan-import",
                  "date":"2026-10-20","amount":12}
             ]}}
        """.trimIndent()).jsonObject)
        val original = document.raw
        val projection = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
        assertEquals("", projection.moneyState.cards.single { it.id == "pan-import" }.last4)
        assertEquals("1881", projection.moneyState.cards.single { it.id == "good-import" }.last4)
        assertTrue(projection.activityState.items.none {
            it.cardLabel?.contains("4242424242424242") == true
        })
        assertEquals(original, document.raw)
    }

    @Test
    fun historicalEmptyAndWhitespaceEventLegAccountsMatchWebTransactionsPage() {
        // Web event accountIds = [...new Set(legs.map(accountId).filter(id => id !== 'credit-card'))].
        // Historical IDs are preserved verbatim, even if unusable for new writes.
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}]},
           "state":{"events":[
             {"id":"historic-legs","kind":"expense","date":"2026-10-20","amount":10,
              "note":"history","category":"Τρόφιμα",
              "legs":[
                {"accountId":"  ","amount":-5},
                {"accountId":"","amount":0},
                {"accountId":"credit-card","amount":0},
                {"accountId":"cash","amount":-5},
                {"accountId":"  ","amount":0}
              ]}
           ]}}
        """.trimIndent()).jsonObject)
        val original = document.raw
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21)).activityState
        val row = state.webLedgerItems.single()
        assertEquals(listOf("  ", "", "cash"), row.legAccountIds.toList())
        assertEquals(listOf("historic-legs"),
            state.copy(accountFilterId = "  ").visibleItems.map { it.id })
        assertEquals(listOf("historic-legs"),
            state.copy(accountFilterId = "").visibleItems.map { it.id })
        assertTrue(state.copy(accountFilterId = "credit-card").visibleItems.isEmpty())
        assertEquals(10.0, state.visibleExpense, 0.000001)
        assertEquals(original, document.raw)
    }

    @Test
    fun duplicatedSeedAndEventIdsKeepEachOwnSignedFlowAndAnalyticsCategoryAmounts() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
            "transactions":[
              {"id":"same","type":"expense","date":"2026-10-03","amount":5,
               "category":"Τρόφιμα","accountId":"cash"},
              {"id":"same","type":"expense","date":"2026-10-04","amount":10,
               "category":"Μεταφορές","accountId":"cash"}
            ]},"state":{"events":[
              {"id":"same","kind":"refund","date":"2026-10-05","amount":4,
               "category":"Τρόφιμα"},
              {"id":"unique","kind":"income","date":"2026-10-06","amount":100}
            ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 21)).activityState
        val rows = state.items.filter { it.id == "same" }.sortedBy { it.rawDate }
        assertEquals(3, rows.size)
        assertEquals(listOf(true, true, false), rows.map { it.isLegacyTransaction })
        assertEquals(listOf(0, 1, 0), rows.map { it.canonicalSourceOrdinal })
        assertEquals(listOf(5.0, 10.0, -4.0), rows.map { it.financeExpenseContribution })
        assertEquals(listOf(mapOf("Τρόφιμα" to 5.0),
            mapOf("Μεταφορές" to 10.0), mapOf("Τρόφιμα" to -4.0)),
            rows.map { it.categoryContributions })
        assertEquals(11.0, state.visibleExpense, 0.001)
        assertEquals(100.0, state.visibleIncome, 0.001)
        assertEquals(89.0, state.visibleNet, 0.001)
        assertFalse(state.isUniqueMutationTarget("same"))
        assertTrue(state.isUniqueMutationTarget("unique"))
        assertEquals(1.0, doc.categoryTotalsBetween("2026-10-01","2026-10-31")
            .getValue("Τρόφιμα"), 0.001)
        val food = state.forCategory("Τρόφιμα", "2026-10-01", "2026-10-31")
        assertEquals(listOf("same", "same"), food.visibleItems.map { it.id })
        assertEquals(listOf(-5.0, 4.0),
            food.visibleItems.sortedBy { it.rawDate }.map { it.amount })
        assertEquals(1.0, food.visibleExpense, 0.001)
        assertEquals(10.0, state.forCategory("Μεταφορές", "2026-10-01","2026-10-31")
            .visibleExpense, 0.001)
        assertEquals(4, state.items.size)
        // No money is changed, even though two imported rows and one event
        // have the exact same server-visible ID.
        assertEquals(89.0, doc.flowBetween("2026-10-01", "2026-10-31").net, 0.001)
    }

    @Test
    fun duplicateEventIdsKeepTheirOwnCreatedAtOrderingAndSignedFinancialValues() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}]},
             "state":{"events":[
              {"id":"duplicate","date":"2026-10-20","createdAt":"2026-10-20T12:00:00Z",
               "kind":"expense","amount":9,"note":"newer",
               "category":"Τρόφιμα","legs":[{"accountId":"cash","amount":-9}]},
              {"id":"duplicate","date":"2026-10-20","createdAt":"2026-10-20T08:00:00Z",
               "kind":"expense","amount":3,"note":"older",
               "category":"Μεταφορές","legs":[{"accountId":"cash","amount":-3}]}
             ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
            .activityState
        val rows = state.items.filter { it.id == "duplicate" }
        assertEquals(listOf("newer", "older"), rows.map { it.note })
        assertEquals(listOf(0, 1), rows.map { it.canonicalSourceOrdinal })
        assertEquals(listOf(9.0, 3.0), rows.map { it.financeExpenseContribution })
        assertEquals(12.0, state.visibleExpense, 0.001)
        assertEquals(-12.0, state.visibleNet, 0.001)
        assertEquals(setOf("duplicate"), state.ambiguousIds)
        assertNull(state.uniqueItem("duplicate"))
    }

    @Test
    fun historicalBalanceUsesWebExactAccountAndTransactionDateRatherThanToday() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[
              {"id":"cash","kind":"cash","name":"Μετρητά"},
              {"id":"payroll","kind":"bank","name":"Μισθοδοσία"}],
              "snapshots":[{"date":"2026-10-01",
                "balances":{"cash":100,"payroll":900}}]},
             "state":{"events":[
              {"id":"first","kind":"transfer","date":"2026-10-03","amount":40,
               "legs":[{"accountId":"cash","amount":40},{"accountId":"payroll","amount":-40}]},
              {"id":"second","kind":"expense","date":"2026-10-03","amount":4,
               "legs":[{"accountId":"payroll","amount":-4}]},
              {"id":"future","kind":"income","date":"2026-10-11","amount":500,
               "legs":[{"accountId":"payroll","amount":500}]}
             ]}}
        """.trimIndent()).jsonObject)
        val row = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
            .activityState.items.first { it.id == "first" }
        // Web event account IDs come from original ledger legs, never from
        // stale optional accountId/from/to hints.
        assertEquals(140.0, canonicalActivityBalanceAtDate(document,
            row.copy(accountId = "payroll", fromAccountId = "payroll",
                toAccountId = "cash"))!!, 0.001)
        assertEquals(856.0, canonicalActivityBalanceAtDate(document,
            row.copy(accountId = null, fromAccountId = null, toAccountId = null,
                legAccountIds = linkedSetOf("credit-card", "payroll")))!!, 0.001)
        // Legacy imports use the Web's direct accountId, then from/to identity.
        assertEquals(856.0, canonicalActivityBalanceAtDate(document,
            row.copy(isLegacyTransaction = true, accountId = "payroll",
                fromAccountId = "cash"))!!, 0.001)
        assertEquals(856.0, canonicalActivityBalanceAtDate(document,
            row.copy(isLegacyTransaction = true, accountId = null,
                fromAccountId = "payroll", toAccountId = "cash"))!!, 0.001)
        assertNull(canonicalActivityBalanceAtDate(document,
            row.copy(accountId = "cash", pendingSync = true)))
        assertNull(canonicalActivityBalanceAtDate(document,
            row.copy(accountId = "cash", rawDate = "not-a-date")))
        assertNull(canonicalActivityBalanceAtDate(document,
            row.copy(legAccountIds = setOf("unknown"), accountId = "cash")))
        assertNull(canonicalActivityBalanceAtDate(document,
            row.copy(legAccountIds = emptySet(), accountId = "cash")))
        assertNull(canonicalActivityBalanceAtDate(document,
            row.copy(accountId = "credit-card", fromAccountId = null, toAccountId = null,
                legAccountIds = setOf("credit-card"))))
        assertEquals(1_356.0, document.accountBalances("2026-10-21").getValue("payroll"), 0.001)
        assertEquals(140.0, canonicalActivityBalanceAtDate(document,
            row.copy(accountId = "payroll"))!!, 0.001)
    }

    @Test
    fun deactivatingCard_preservesTotalDebtAndDoesNotAssignItToRemainingCard() {
        val document = creditFixture()
        val before = projectCanonicalProduct(document, LocalDate.of(2026, 9, 10)).moneyState
        val removed = DeactivateCanonicalCard("old", "2026-09-10T12:00:00Z").apply(document)
        val afterProjection = projectCanonicalProduct(removed, LocalDate.of(2026, 9, 10))
        val after = afterProjection.moneyState

        assertEquals(250.0, canonicalCreditOutstanding(before), 0.001)
        assertEquals(canonicalCreditOutstanding(before), canonicalCreditOutstanding(after), 0.001)
        assertEquals(750.0, canonicalNetPosition(after), 0.001)
        assertEquals("remaining", after.cards.single().id)
        assertEquals(50.0, after.cards.single().currentBalance, 0.001)
        assertEquals(document.state["events"], removed.state["events"])
        val retainedPurchase = afterProjection.activityState.items.first { it.id == "old-purchase" }
        assertEquals("card_purchase", retainedPurchase.canonicalKind)
        assertEquals("Αγορά με πιστωτική", retainedPurchase.typeLabel)
        assertEquals(4, afterProjection.activityState.visibleItems.count {
            it.canonicalKind == "card_purchase" || it.canonicalKind == "card_payment"
        })
        assertTrue(after.cards.any { card -> card.activity.any { it.id == "new-purchase" } })
        assertTrue(after.cards.any { card -> card.activity.any { it.id == "payment" } })
        assertEquals("old", retainedPurchase.cardId)
        assertEquals("Κάρτα", retainedPurchase.cardLabel)
    }

    @Test
    fun aggregateDebtSurvivesNoVisibleCardsAndResetsSyntheticSnapshotDebtPerWeb() {
        // Web domain.ts baseSnapshot: synthetic credit-card is forcibly reset to 0;
        // current ledger legs (200 + 80 - 30) are the only credit liability.
        val projection = projectCanonicalProduct(creditFixture(snapshotDebt = 300.0, cards = ""), LocalDate.of(2026, 9, 10))
        assertTrue(projection.moneyState.cards.isEmpty())
        assertEquals(250.0, canonicalCreditOutstanding(projection.moneyState), 0.001)
        assertEquals(750.0, canonicalNetPosition(projection.moneyState), 0.001)
    }

    private fun creditFixture(
        snapshotDebt: Double = 0.0,
        cards: String = """{"id":"old","kind":"credit","active":true},{"id":"remaining","kind":"credit","active":true}""",
    ) = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"bank","name":"Bank","kind":"bank"}],
          "snapshots":[{"date":"2026-09-01","balances":{"bank":1000,"credit-card":${-snapshotDebt}}}]},
         "state":{"cards":[$cards],"events":[
          {"id":"old-purchase","date":"2026-09-02","kind":"card_purchase","cardId":"old","amount":200,"creditDelta":-200,"legs":[{"accountId":"credit-card","amount":-200}]},
          {"id":"new-purchase","date":"2026-09-03","kind":"card_purchase","cardId":"remaining","amount":80,"creditDelta":-80,"legs":[{"accountId":"credit-card","amount":-80}]},
          {"id":"payment","date":"2026-09-04","kind":"card_payment","cardId":"remaining","amount":30,"creditDelta":30,"legs":[{"accountId":"credit-card","amount":30}]},
          {"id":"future","date":"2026-12-01","kind":"card_purchase","cardId":"remaining","amount":900,"creditDelta":-900,"legs":[{"accountId":"credit-card","amount":-900}]}
         ]}}
    """.trimIndent()).jsonObject)

    @Test
    fun eventLegOnlyAccountAttributionMatchesWebTransactionAccountFilterAndLabels() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[
              {"id":"cash","kind":"cash","name":"Μετρητά"},
              {"id":"payroll","kind":"bank","name":"Μισθοδοσία"},
              {"id":"savings","kind":"bank","name":"Αποταμίευση"}
            ]},"state":{"events":[
              {"id":"leg-transfer","kind":"transfer","date":"2026-10-16","amount":40,
               "legs":[{"accountId":"cash","amount":-40},{"accountId":"payroll","amount":40}]},
              {"id":"card-pay","kind":"card_payment","date":"2026-10-17","amount":15,
               "legs":[{"accountId":"payroll","amount":-15},{"accountId":"credit-card","amount":15}]},
              {"id":"explicit-route","kind":"transfer","date":"2026-10-18","amount":10,
               "fromAccountId":"payroll","toAccountId":"savings",
               "legs":[{"accountId":"payroll","amount":-10},{"accountId":"savings","amount":10}]}
            ]}}
        """.trimIndent()).jsonObject)
        val ledger = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 20)).activityState
        val transfer = ledger.items.first { it.id == "leg-transfer" }
        assertEquals(setOf("cash", "payroll"), transfer.legAccountIds)
        assertEquals("Μετρητά → Μισθοδοσία", transfer.accountLabel)
        assertEquals(listOf("leg-transfer"),
            ledger.copy(accountFilterId = "cash").visibleItems.map { it.id })
        assertEquals(listOf("explicit-route", "card-pay", "leg-transfer"),
            ledger.copy(accountFilterId = "payroll").visibleItems.map { it.id })
        assertEquals(3, ledger.items.size)
        assertEquals(2, ledger.webLedgerItems.size)

        val payment = ledger.items.first { it.id == "card-pay" }
        assertEquals("Μισθοδοσία", payment.accountLabel)
        assertEquals(setOf("payroll"), payment.legAccountIds)
        assertFalse(payment.legAccountIds.contains("credit-card"))
        val explicit = ledger.items.first { it.id == "explicit-route" }
        assertEquals("Μισθοδοσία → Αποταμίευση", explicit.accountLabel)
        assertEquals(listOf("explicit-route"),
            ledger.copy(accountFilterId = "savings").visibleItems.map { it.id })
    }



    @Test
    fun legacyImportedAccountPathUsesAllWebEndpointIdsInOrderIncludingDuplicates() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[
              {"id":"cash","kind":"cash","name":"Μετρητά"},
              {"id":"payroll","kind":"bank","name":"Μισθοδοσία"},
              {"id":"savings","kind":"bank","name":"Αποταμίευση"}
            ],"transactions":[
              {"id":"full","date":"2026-10-20","type":"transfer","amount":10,
               "accountId":"cash","fromAccountId":"payroll","toAccountId":"savings"},
              {"id":"repeat","date":"2026-10-20","type":"expense","amount":2,
               "accountId":"cash","fromAccountId":"cash","toAccountId":"cash"},
              {"id":"gap","date":"2026-10-20","type":"transfer","amount":8,
               "accountId":"cash","toAccountId":"savings"},
              {"id":"from-to","date":"2026-10-20","type":"transfer","amount":4,
               "fromAccountId":"payroll","toAccountId":"savings"},
              {"id":"none","date":"2026-10-20","type":"expense","amount":1},
              {"id":"unknown","date":"2026-10-20","type":"transfer","amount":1,
               "accountId":"","fromAccountId":"foreign","toAccountId":"payroll"}
            ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
            .activityState
        fun row(id: String) = state.items.single { it.id == id }
        assertTrue(state.items.all { it.isLegacyTransaction })
        assertEquals("Μετρητά → Μισθοδοσία → Αποταμίευση", row("full").accountLabel)
        assertEquals("Μετρητά → Μετρητά → Μετρητά", row("repeat").accountLabel)
        assertEquals("Μετρητά → Αποταμίευση", row("gap").accountLabel)
        assertEquals("Μισθοδοσία → Αποταμίευση", row("from-to").accountLabel)
        assertEquals("—", row("none").accountLabel)
        assertEquals("foreign → Μισθοδοσία", row("unknown").accountLabel)
        assertEquals(setOf("full", "repeat", "gap"),
            state.copy(accountFilterId = "cash").visibleItems.map { it.id }.toSet())
        assertEquals(setOf("full", "gap", "from-to"),
            state.copy(accountFilterId = "savings").visibleItems.map { it.id }.toSet())
        assertEquals(listOf("unknown"),
            state.copy(accountFilterId = "foreign").visibleItems.map { it.id })
    }

    @Test
    fun sameDateLedgerRowsSortByWebIdAndPreserveSourceOrderForRepeatedIds() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"id-b","date":"2026-10-20","type":"expense","amount":2,
                 "accountId":"cash","note":"legacy-b"},
                {"id":"dup","date":"2026-10-20","type":"expense","amount":3,
                 "accountId":"cash","note":"legacy-first"},
                {"id":"dup","date":"2026-10-20","type":"expense","amount":4,
                 "accountId":"cash","note":"legacy-second"}
              ]},"state":{"events":[
                {"id":"id-z","date":"2026-10-20","kind":"expense","amount":5,
                 "createdAt":"2026-10-20T07:00:00Z","note":"event-z"},
                {"id":"id-a","date":"2026-10-20","kind":"expense","amount":6,
                 "createdAt":"2026-10-20T23:00:00Z","note":"event-a"},
                {"id":"dup","date":"2026-10-20","kind":"expense","amount":7,
                 "createdAt":"2026-10-20T12:00:00Z","note":"event-dup"}
              ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
            .activityState
        assertEquals(listOf("id-z", "id-b", "id-a", "dup", "dup", "dup"),
            state.visibleItems.map { it.id })
        assertEquals(listOf("legacy-first", "legacy-second", "event-dup"),
            state.visibleItems.filter { it.id == "dup" }.map { it.note })
        assertEquals(setOf("dup"), state.ambiguousIds)
        assertNull(state.uniqueItem("dup"))
        assertEquals(listOf("dup", "dup", "dup", "id-a", "id-b", "id-z"),
            state.copy(sortOldestFirst = true).visibleItems.map { it.id })
        // Ledger ordering changes only presentation, never canonical money.
        assertEquals(27.0, state.visibleExpense, 0.001)
    }


    @Test
    fun mixedCaseHistoricalIdsUseWebLocaleCompareForBothSortDirections() {
        // In Web TransactionsPage, "id-a".localeCompare("id-A") < 0
        // (also for el-GR), while Kotlin String.compareTo reverses that
        // relative order. Equal IDs remain in original source order.
        val document=CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}],
            "transactions":[
              {"id":"id-A","date":"2026-10-12","type":"expense","amount":1,
               "accountId":"cash","note":"upper"},
              {"id":"id-a","date":"2026-10-12","type":"expense","amount":2,
               "accountId":"cash","note":"lower-first"},
              {"id":"id-a","date":"2026-10-12","type":"expense","amount":3,
               "accountId":"cash","note":"lower-second"}
            ]},"state":{"events":[
              {"id":"id-z","date":"2026-10-12","kind":"expense","amount":4,"note":"z"},
              {"id":"id-a","date":"2026-10-12","kind":"expense","amount":5,"note":"lower-event"}
            ]}}
        """.trimIndent()).jsonObject)
        val original=document.raw
        val state=projectCanonicalProduct(document,LocalDate.of(2026,10,21)).activityState
        assertEquals(listOf("z","upper","lower-first","lower-second","lower-event"),
            state.visibleItems.map { it.note })
        assertEquals(listOf("lower-first","lower-second","lower-event","upper","z"),
            state.copy(sortOldestFirst=true).visibleItems.map { it.note })
        assertEquals(15.0,state.visibleExpense,0.000001)
        assertEquals(original,document.raw)
    }

    @Test
    fun fullMonthNativeActivityIncludesCardEventsWithoutDoubleCountingOperationalTotals() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"sept-income","date":"2026-09-10","type":"income","amount":80,
                 "accountId":"cash"},
                {"id":"oct-income","date":"2026-10-10","type":"income","amount":200,
                 "accountId":"cash"},
                {"id":"oct-expense","date":"2026-10-12","type":"expense","amount":40,
                 "accountId":"cash"},
                {"id":"oct-future","date":"2026-10-29","type":"expense","amount":30,
                 "accountId":"cash"},
                {"id":"november","date":"2026-11-01","type":"expense","amount":99,
                 "accountId":"cash"}
              ]},"state":{"events":[
                {"id":"oct-event","date":"2026-10-20","kind":"income","amount":7},
                {"id":"sept-event","date":"2026-09-11","kind":"expense","amount":8},
                {"id":"credit-purchase","date":"2026-10-19","kind":"card_purchase",
                 "amount":100,"cardId":"card"},
                {"id":"credit-payment","date":"2026-10-20","kind":"card_payment",
                 "amount":20,"cardId":"card"}
              ]}}
        """.trimIndent()).jsonObject)
        val projected = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21))
        val overview = projected.activityState.monthOverview!!
        val monthFlow = document.canonicalOperationalMonthlyFlow("2026-10")
        val previousFlow = document.canonicalOperationalMonthlyFlow("2026-09")
        val throughToday = document.canonicalOperationalMonthlyFlow("2026-10", "2026-10-21")
        assertEquals("2026-10", overview.month)
        assertEquals(monthFlow.income, overview.income, 0.001)
        assertEquals(monthFlow.expense, overview.expense, 0.001)
        assertEquals(monthFlow.net, overview.net, 0.001)
        assertEquals(previousFlow.income, overview.previousIncome, 0.001)
        assertEquals(previousFlow.expense, overview.previousExpense, 0.001)
        assertEquals(previousFlow.net, overview.previousNet, 0.001)
        assertEquals(6, overview.transactionCount) // 3 imported + 3 canonical events, including both card types
        assertEquals(2, overview.previousTransactionCount)
        assertTrue("Full Web month includes later actual rows",
            overview.expense > throughToday.expense)
        assertEquals(9, projected.activityState.items.size)
        assertEquals(7, projected.activityState.webLedgerItems.size)
        val filtered = projected.activityState.copy(
            query = "oct-income", accountFilterId = "cash", ledgerDateFrom = "2026-10-10",
            ledgerDateTo = "2026-10-10",
        )
        assertEquals(overview, filtered.monthOverview)
        assertEquals(overview, filtered.forCategory("Λοιπά", "2026-10-01", "2026-10-31").monthOverview)
        val monthOnly = reduceActivity(filtered, ActivityAction.ShowOverviewMonth)
        assertTrue(monthOnly.showingOverviewMonth)
        assertEquals(overview.transactionCount, monthOnly.visibleItems.size)
        assertEquals(setOf("oct-income", "oct-expense", "oct-future", "oct-event",
            "credit-purchase", "credit-payment"), monthOnly.visibleItems.map { it.id }.toSet())
        assertEquals(1, monthOnly.visibleItems.count { it.canonicalKind == "card_payment" })
        assertEquals(1, monthOnly.visibleItems.count { it.canonicalKind == "card_purchase" })
        assertEquals(monthFlow.expense, overview.expense, 0.001)
        assertEquals(projected.activityState.items, monthOnly.items)
        assertEquals(overview, monthOnly.monthOverview)
        assertEquals(7, projected.activityState.webLedgerItems.size)
        assertEquals(projected.activityState.mobileLedgerItems.size,
            reduceActivity(monthOnly, ActivityAction.ClearSearchAndFilters).visibleItems.size)
    }


    @Test
    fun monthSourceOptionsUseReviewedEffectiveRowsWithoutDeletedOrPastLabels() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"retired","type":"expense","date":"2026-09-20","amount":9,
                 "category":"Ανενεργή κατηγορία"},
                {"id":"reviewed","type":"expense","date":"2026-10-20","amount":12,
                 "category":"Παλιά ταξινόμηση"},
                {"id":"deleted","type":"expense","date":"2026-10-21","amount":5,
                 "category":"Διαγραμμένη κατηγορία"}
              ]},"state":{"overrides":{
                "reviewed":{"id":"reviewed","type":"expense","date":"2026-10-20",
                 "amount":12,"category":"Ενημερωμένη κατηγορία"}
              },"deleted":["deleted"],"events":[
                {"id":"refund","kind":"refund","date":"2026-10-19","amount":7},
                {"id":"september-transfer","kind":"transfer","date":"2026-09-18",
                 "amount":3},
                {"id":"card-only","kind":"card_purchase","date":"2026-10-18",
                 "amount":2}
              ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
            .activityState
        assertTrue(state.availableCategories.contains("Ανενεργή κατηγορία"))
        assertTrue(state.typeOptions.any { it.id == "transfer" })
        val month = reduceActivity(state, ActivityAction.ShowOverviewMonth)
        assertEquals(setOf("reviewed", "refund", "card-only"), month.visibleItems.map { it.id }.toSet())
        assertEquals(3, month.monthOverview!!.transactionCount)
        assertTrue("Reviewed source must become the selectable label",
            month.availableCategories.contains("Ενημερωμένη κατηγορία"))
        assertFalse(month.availableCategories.contains("Παλιά ταξινόμηση"))
        assertFalse(month.availableCategories.contains("Ανενεργή κατηγορία"))
        assertFalse(month.availableCategories.contains("Διαγραμμένη κατηγορία"))
        assertEquals(setOf("expense", "refund", "card_purchase"), month.typeOptions.map { it.id }.toSet())
        assertEquals(state.items, month.items)
        assertEquals(state.monthOverview, month.monthOverview)
        val cleared = reduceActivity(month, ActivityAction.ClearSearchAndFilters)
        assertTrue(cleared.availableCategories.contains("Ανενεργή κατηγορία"))
        assertEquals(state.items, cleared.items)
    }


    @Test
    fun monthSelectionSurvivesFinanceReprojectionAndRollsOnlyAtCalendarBoundary() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"sept","type":"expense","date":"2026-09-10","amount":9},
                {"id":"oct","type":"expense","date":"2026-10-20","amount":12},
                {"id":"nov","type":"expense","date":"2026-11-04","amount":3}
              ]},"state":{"events":[
                {"id":"card","kind":"card_purchase","date":"2026-10-21","amount":4}
              ]}}
        """.trimIndent()).jsonObject)
        val original = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
        val selected = reduceActivity(original.activityState, ActivityAction.ShowOverviewMonth)
        val narrowed = reduceActivity(selected, ActivityAction.ApplyFilters(
            type = app.myfinhub.android.feature.activity.ActivityFilter.ALL,
            accountId = null, category = null,
            dateFrom = "2026-10-15", dateTo = "2026-10-31",
        ))
        assertTrue(narrowed.monthSourceSelected)
        val withUserScope = original.copy(activityState = narrowed)
        val refreshed = projectCanonicalProduct(
            document, LocalDate.of(2026, 10, 23), previous = withUserScope,
        )
        assertTrue(refreshed.activityState.showingOverviewMonth)
        assertEquals("2026-10-15", refreshed.activityState.ledgerDateFrom)
        assertEquals(listOf("card", "oct"), refreshed.activityState.visibleItems.map { it.id })
        assertEquals(original.activityState.items, refreshed.activityState.items)
        val rolled = projectCanonicalProduct(
            document, LocalDate.of(2026, 11, 5), previous = refreshed,
        )
        assertTrue(rolled.activityState.showingOverviewMonth)
        assertEquals("2026-11", rolled.activityState.monthOverview!!.month)
        assertEquals("2026-11-01", rolled.activityState.ledgerDateFrom)
        assertEquals("2026-11-30", rolled.activityState.ledgerDateTo)
        assertEquals(listOf("nov"), rolled.activityState.visibleItems.map { it.id })
        assertEquals(3, rolled.activityState.items.count { !it.canonicalKind.startsWith("card_") })
        val history = reduceActivity(rolled.activityState, ActivityAction.ClearSearchAndFilters)
        assertFalse(history.monthSourceSelected)
        assertEquals(4, history.visibleItems.size)
    }


    @Test
    fun arbitraryWebCalendarMonthProjectionCountsActualSourceAndSurvivesRefresh() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"january","type":"income","date":"2026-01-12","amount":150,
                 "category":"Μισθοδοσία"},
                {"id":"september","type":"expense","date":"2026-09-13","amount":12,
                 "category":"Τρόφιμα"},
                {"id":"october","type":"expense","date":"2026-10-21","amount":40,
                 "category":"Καφές"},
                {"id":"retired","type":"expense","date":"2026-09-20","amount":1,
                 "category":"Ιστορικό"}
              ]},"state":{"deleted":["retired"],"events":[
                {"id":"sept-refund","kind":"refund","date":"2026-09-17","amount":5},
                {"id":"oct-card","kind":"card_purchase","date":"2026-10-20",
                 "cardId":"credit","amount":100}
              ]}}
        """.trimIndent()).jsonObject)
        val projected = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
        val sept = projectCanonicalActivityMonthOverview(document, YearMonth.of(2026, 9))
        val oct = projectCanonicalActivityMonthOverview(document, YearMonth.of(2026, 10))
        assertEquals("2026-09", sept.month)
        assertEquals(2, sept.transactionCount)
        assertEquals(2, oct.transactionCount)
        assertEquals(
            document.canonicalOperationalMonthlyFlow("2026-09").expense,
            sept.expense, 0.001,
        )
        assertEquals(
            document.canonicalOperationalMonthlyFlow("2026-10").expense,
            oct.expense, 0.001,
        )
        val chosen = projected.activityState.selectOverviewMonth(sept)
        assertEquals(listOf("sept-refund", "september"), chosen.visibleItems.map { it.id }.toSet().sorted())
        assertTrue(chosen.availableCategories.contains("Τρόφιμα"))
        assertFalse(chosen.availableCategories.contains("Καφές"))
        val refreshed = projectCanonicalProduct(
            document, LocalDate.of(2026, 11, 10),
            previous = projected.copy(activityState = chosen),
        )
        assertEquals("2026-09", refreshed.activityState.monthOverview!!.month)
        assertTrue(refreshed.activityState.showingOverviewMonth)
        assertEquals("2026-09-01", refreshed.activityState.ledgerDateFrom)
        assertEquals("2026-09-30", refreshed.activityState.ledgerDateTo)
        assertEquals(chosen.visibleItems, refreshed.activityState.visibleItems)
        val january = projected.activityState.selectOverviewMonth(
            projectCanonicalActivityMonthOverview(document, YearMonth.of(2026, 1)),
        )
        assertEquals(listOf("january"), january.visibleItems.map { it.id })
        assertEquals(1, january.monthOverview!!.transactionCount)
        assertEquals(projected.activityState.items, january.items)
        assertEquals(document, projected.document)
    }


    @Test
    fun monthDefaultFilterStateMatchesSourceEffectiveLegacyAndNonCardEvents() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"oct1","type":"expense","date":"2026-10-03","amount":12},
                {"id":"oct2","type":"income","date":"2026-10-17","amount":100},
                {"id":"september","type":"expense","date":"2026-09-10","amount":7}
              ]},"state":{"events":[
                {"id":"refund","kind":"refund","date":"2026-10-20","amount":2},
                {"id":"card","kind":"card_purchase","date":"2026-10-19","amount":4}
              ]}}
        """.trimIndent()).jsonObject)
        val projection = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
        val month = reduceActivity(projection.activityState, ActivityAction.ShowOverviewMonth)
        assertEquals(4, month.monthOverview!!.transactionCount)
        assertEquals(month.monthOverview!!.transactionCount, month.scopeSourceItems.size)
        assertEquals(0, month.activeFilterCount)
        assertFalse(month.hasActiveListScope)
        assertEquals(setOf("oct1","oct2","refund","card"), month.visibleItems.map { it.id }.toSet())
        val onlyExpense = month.copy(typeFilterId = "expense")
        assertEquals(1, onlyExpense.activeFilterCount)
        assertEquals(listOf("oct1"), onlyExpense.visibleItems.map { it.id })
        assertEquals(4, onlyExpense.scopeSourceItems.size)
        assertEquals(month.monthOverview, onlyExpense.monthOverview)
        assertEquals(document, projection.document)
    }


    @Test
    fun monthResetRestoresCanonicalEffectiveTransactionsWithoutFinanceMutation() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"sept","type":"expense","date":"2026-09-17","amount":9,
                 "category":"Τρόφιμα"},
                {"id":"oct","type":"income","date":"2026-10-13","amount":90}
              ]},"state":{"events":[
                {"id":"refund","kind":"refund","date":"2026-09-20","amount":5},
                {"id":"card-only","kind":"card_purchase","date":"2026-09-18","amount":100}
              ]}}
        """.trimIndent()).jsonObject)
        val projected = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
        val historic = projected.activityState.selectOverviewMonth(
            projectCanonicalActivityMonthOverview(document, YearMonth.of(2026, 9)),
        )
        val filtered = historic.copy(
            query = "αδύνατη αναζήτηση",
            typeFilterId = "income", ledgerCategoryFilter = "Τρόφιμα",
        )
        assertTrue(filtered.visibleItems.isEmpty())
        val reset = reduceActivity(filtered, ActivityAction.ClearFilters)
        assertEquals("", reset.query)
        assertEquals(setOf("sept", "refund", "card-only"), reset.visibleItems.map { it.id }.toSet())
        assertEquals(3, reset.monthOverview!!.transactionCount)
        assertTrue(reset.typeOptions.any { it.id == "card_purchase" })
        assertEquals(projected.activityState.items, reset.items)
        assertEquals(projected.document, document)
        val refreshed = projectCanonicalProduct(
            document, LocalDate.of(2026, 11, 3),
            previous = projected.copy(activityState = reset),
        )
        assertTrue(refreshed.activityState.showingOverviewMonth)
        assertEquals("2026-09", refreshed.activityState.monthOverview!!.month)
        assertEquals(reset.visibleItems, refreshed.activityState.visibleItems)
    }


    @Test
    fun realWebLedgerDescriptionsRemainDistinctFromCategoryAcrossImportAndEvent() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"hist","type":"expense","date":"2026-10-20","amount":8,
                 "accountId":"cash","category":"Τρόφιμα",
                 "note":"Καφές γραφείου"},
                {"id":"no-note","type":"expense","date":"2026-10-19","amount":2,
                 "accountId":"cash","category":"Καφές"}
              ]},"state":{"overrides":{
                "hist":{"id":"hist","type":"expense","date":"2026-10-20",
                  "amount":8,"accountId":"cash","category":"Τρόφιμα",
                  "note":"Πρωινός καφές\nΚαταχώριση override"}
              },"events":[
                {"id":"event","kind":"expense","date":"2026-10-18",
                 "amount":11,"category":"Μεταφορές","note":"Εισιτήριο"},
                {"id":"multi","kind":"expense","date":"2026-10-17",
                 "amount":4,"category":"Μεταφορές","note":"Διαδρομή\nΣχόλιο"},
                {"id":"card-only","kind":"card_payment","date":"2026-10-16",
                 "amount":20,"note":"Πληρωμή κάρτας"}
              ]}}
        """.trimIndent()).jsonObject)
        val projected = projectCanonicalProduct(document, LocalDate.of(2026, 10, 22))
        val state = reduceActivity(projected.activityState, ActivityAction.ShowOverviewMonth)
        val rows = state.visibleItems.associateBy { it.id }
        assertEquals(5, rows.size)
        assertEquals("Πρωινός καφές", rows.getValue("hist").webLedgerDisplayTitle())
        assertEquals("Καταχώριση override", rows.getValue("hist").webNoteParts().comment)
        assertTrue(rows.getValue("hist").isLegacyOverridden)
        assertEquals("Τρόφιμα", rows.getValue("hist").webLedgerCategoryLabel())
        assertEquals("Χωρίς περιγραφή", rows.getValue("no-note").webLedgerDisplayTitle())
        assertEquals("Εισιτήριο", rows.getValue("event").webLedgerDisplayTitle())
        assertEquals("Μεταφορές", rows.getValue("event").webLedgerCategoryLabel())
        assertEquals("Διαδρομή", rows.getValue("multi").webLedgerDisplayTitle())
        assertEquals("Σχόλιο", rows.getValue("multi").webNoteParts().comment)
        assertTrue(rows.containsKey("card-only"))
        assertEquals(5, state.monthOverview!!.transactionCount)
        assertEquals(projected.document, document)
    }

    @Test
    fun canonicalEventAccountLabelAndFilterIgnoreContradictoryOptionalRoute() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[
              {"id":"cash","kind":"cash","name":"Μετρητά"},
              {"id":"payroll","kind":"bank","name":"Μισθοδοσία"},
              {"id":"savings","kind":"bank","name":"Αποταμίευση"}
            ]},"state":{"events":[
              {"id":"stale-route","kind":"transfer","date":"2026-10-20","amount":12,
               "accountId":"savings","fromAccountId":"savings","toAccountId":"savings",
               "legs":[{"accountId":"cash","amount":-12},{"accountId":"payroll","amount":12}]},
              {"id":"no-legs","kind":"adjustment","date":"2026-10-19","amount":0,
               "accountId":"savings","legs":[]}
            ]}}
        """.trimIndent()).jsonObject)
        val activity = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 21)).activityState
        val transfer = activity.items.first { it.id == "stale-route" }
        assertEquals(setOf("cash", "payroll"), transfer.legAccountIds)
        assertEquals("Μετρητά → Μισθοδοσία", transfer.accountLabel)
        assertEquals("—", activity.items.first { it.id == "no-legs" }.accountLabel)
        assertEquals(listOf("stale-route"),
            activity.copy(accountFilterId = "cash").visibleItems.map { it.id })
        assertEquals(listOf("stale-route"),
            activity.copy(accountFilterId = "payroll").visibleItems.map { it.id })
        assertTrue(activity.copy(accountFilterId = "savings").visibleItems.isEmpty())
        assertEquals(2, activity.visibleItems.size)
    }

    @Test
    fun productionLedgerCategoryFiltersUseWebLegacyAndEventLabelsAndPaths() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"imported","date":"2026-10-10","type":"expense","amount":9,
                 "accountId":"cash","note":"Ιστορικό"},
                {"id":"historic-sub","date":"2026-10-11","type":"expense","amount":4,
                 "accountId":"cash","category":"Τρόφιμα","subcategory":"Καφές"}
              ]},"state":{"events":[
                {"id":"refund","date":"2026-10-12","kind":"refund","amount":5},
                {"id":"split","date":"2026-10-13","kind":"split","amount":20,
                 "parts":[{"category":"Τρόφιμα","amount":8},
                          {"category":"Μεταφορές","amount":12}]}
              ]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 20)).activityState
        assertTrue(state.items.first { it.id == "imported" }.isLegacyTransaction)
        assertFalse(state.items.first { it.id == "refund" }.isLegacyTransaction)
        assertEquals(listOf("historic-sub"),
            state.copy(ledgerCategoryFilter = "Τρόφιμα › Καφές").visibleItems.map { it.id })
        assertEquals(listOf("imported"),
            state.copy(ledgerCategoryFilter = "Άλλο").visibleItems.map { it.id })
        assertEquals(listOf("refund"),
            state.copy(ledgerCategoryFilter = "Επιστροφή χρημάτων").visibleItems.map { it.id })
        assertEquals(listOf("split"),
            state.copy(ledgerCategoryFilter = "Επιμέρους κατηγορίες").visibleItems.map { it.id })
        assertEquals(listOf("split", "historic-sub"),
            state.forCategory("Τρόφιμα", "2026-10-01", "2026-10-31")
                .visibleItems.map { it.id })
    }

    @Test
    fun splitPartDetailProjectionRetainsOriginalServerOrderWithoutTouchingSignedAnalytics() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}]},
             "state":{"events":[
               {"id":"split","kind":"split","date":"2026-10-21","amount":30,
                "parts":[
                  {"id":"coffee","label":"Σνακ","category":"Τρόφιμα",
                   "subcategory":"Καφές","amount":8},
                  {"id":"trip","category":"Μεταφορές","amount":22}
                ]},
               {"id":"normal","kind":"expense","date":"2026-10-21","amount":5,
                "category":"Άλλο"}
             ]}}
        """.trimIndent()).jsonObject)
        val activity = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 21)).activityState
        val split = activity.items.first { it.id == "split" }
        assertEquals("split", split.canonicalKind)
        assertEquals(listOf("Σνακ", "Μεταφορές"), split.splitParts.map { it.displayLabel })
        assertEquals(listOf("Τρόφιμα › Καφές", "Μεταφορές"), split.splitParts.map { it.categoryPath })
        assertEquals(listOf(8.0, 22.0), split.splitParts.map { it.amount })
        assertEquals(30.0, split.financeExpenseContribution!!, 0.001)
        assertTrue(activity.items.first { it.id == "normal" }.splitParts.isEmpty())
        val scoped = activity.forCategory("Τρόφιμα", "2026-10-01", "2026-10-31")
        assertEquals(listOf("split"), scoped.visibleItems.map { it.id })
        assertEquals(-8.0, scoped.visibleItems.single().amount, 0.001)
        assertEquals(split.splitParts, scoped.visibleItems.single().splitParts)
    }

    @Test
    fun reviewedLegacyRefundAndZeroImpactWithdrawalUseWebDisplayNotRawExpenseSign() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"refund","type":"expense","date":"2026-10-09",
                 "amount":35,"accountId":"cash","category":"Τρόφιμα"},
                {"id":"withdrawal","type":"expense","date":"2026-10-10",
                 "amount":20,"accountId":"cash","category":"Μετρητά"},
                {"id":"spend","type":"expense","date":"2026-10-11",
                 "amount":15,"accountId":"cash","category":"Τρόφιμα"}
              ]},"state":{"reviewDecisions":{
                "refund":{"status":"confirmed","semanticKind":"refund"},
                "withdrawal":{"status":"confirmed","semanticKind":"withdrawal"}
              },"events":[{"id":"split","kind":"split","date":"2026-10-12","amount":30,
                "parts":[{"id":"first","label":"Πρωινό","category":"Τρόφιμα",
                          "subcategory":"Καφές","amount":8},
                         {"id":"second","label":"Εισιτήριο","category":"Μεταφορές",
                          "subcategory":"Λεωφορείο","amount":22}]}]}}
        """.trimIndent()).jsonObject)
        val activity = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21)).activityState
        val refund = activity.items.first { it.id == "refund" }
        assertEquals(-35.0, refund.amount, 0.001)
        assertEquals(-35.0, refund.financeExpenseContribution!!, 0.001)
        assertEquals(app.myfinhub.android.feature.activity.formatSignedEuro(35.0),
            app.myfinhub.android.feature.activity.formatActivityFlowEuro(refund))
        val withdrawal = activity.items.first { it.id == "withdrawal" }
        assertEquals(0.0, withdrawal.financeExpenseContribution!!, 0.001)
        assertEquals(app.myfinhub.android.feature.activity.formatSignedEuro(20.0).removePrefix("+"),
            app.myfinhub.android.feature.activity.formatActivityFlowEuro(withdrawal))
        assertEquals(app.myfinhub.android.feature.activity.formatSignedEuro(-15.0),
            app.myfinhub.android.feature.activity.formatActivityFlowEuro(
                activity.items.first { it.id == "spend" }))
        assertEquals(listOf("split"), activity.copy(query = "Λεωφορείο").visibleItems.map { it.id })
        assertEquals(listOf("split"), activity.copy(query = "Πρωινό").visibleItems.map { it.id })
        assertEquals(10.0, activity.visibleExpense, 0.001)
        assertEquals(-10.0, activity.visibleNet, 0.001)
    }

    @Test
    fun confirmedLegacyClassificationControlsReadFiltersAndPartsWithoutRewritingHistory() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
                "snapshots":[{"date":"2026-10-01","balances":{"cash":100}}]},
             "state":{"customTransactions":[
                  {"id":"split","type":"expense","date":"2026-10-12","amount":40,"accountId":"cash","category":"Raw split"},
                  {"id":"refund","type":"expense","date":"2026-10-12","amount":10,"accountId":"cash","category":"Raw refund","subcategory":"Old"},
                  {"id":"transfer","type":"expense","date":"2026-10-12","amount":7,"accountId":"cash","category":"Raw transfer"},
                  {"id":"saving","type":"expense","date":"2026-10-12","amount":3,"accountId":"cash","category":"Pay & Save"},
                  {"id":"kept","type":"expense","date":"2026-10-12","amount":4,"accountId":"cash","category":"Food"},
                  {"id":"snoozed","type":"expense","date":"2026-10-12","amount":5,"accountId":"cash","category":"Food"},
                  {"id":"unsupported","type":"expense","date":"2026-10-12","amount":6,"accountId":"cash","category":"Food"},
                  {"id":"advisory","type":"expense","date":"2026-10-12","amount":8,"accountId":"cash","note":"Pay & Save","category":"Food"}
                ],
             "reviewDecisions":{
               "split":{"status":"confirmed","semanticKind":"split","parts":[
                 {"id":"a","label":"Groceries","category":"Food","subcategory":"Market","amount":20,"kind":"expense"},
                 {"id":"b","label":"Returned","category":"Food","amount":8,"kind":"refund"},
                 {"id":"c","label":"Bonus","category":"Salary","amount":3,"kind":"income"},
                 {"id":"d","label":"Goal","category":"Saving","amount":9,"kind":"saving"}]},
               "refund":{"status":"confirmed","semanticKind":"refund","category":"Home"},
               "transfer":{"status":"confirmed","semanticKind":"transfer"},
               "kept":{"status":"kept","semanticKind":"refund","category":"Ignore"},
               "snoozed":{"status":"snoozed","semanticKind":"transfer"},
               "unsupported":{"status":"confirmed","semanticKind":"lending"}
             }}}
        """.trimIndent()).jsonObject)
        val today = LocalDate.of(2026, 10, 12)
        val projection = projectCanonicalProduct(document, today)
        val state = projection.activityState
        val rows = state.items.associateBy { it.id }
        val split = rows.getValue("split")
        assertEquals("expense", split.canonicalKind)
        assertEquals("Raw split", split.category)
        assertEquals(-40.0, split.amount, 0.001)
        assertEquals("split", split.ledgerKind)
        assertEquals(listOf("expense", "refund", "income", "saving"), split.splitParts.map { it.reviewedKind })
        assertEquals("Επιμέρους κατηγορίες", split.webLedgerCategoryLabel())
        assertEquals("Home", rows.getValue("refund").ledgerCategory)
        assertNull(rows.getValue("refund").ledgerSubcategory)
        assertEquals("Old", rows.getValue("refund").subcategory)
        assertEquals("saving_cash_offset", rows.getValue("saving").ledgerKind)
        assertEquals("expense", rows.getValue("kept").ledgerKind)
        assertEquals("expense", rows.getValue("snoozed").ledgerKind)
        assertEquals("expense", rows.getValue("unsupported").ledgerKind)
        assertEquals("expense", rows.getValue("advisory").ledgerKind)
        assertEquals(setOf("split", "refund", "transfer", "saving_cash_offset", "expense"),
            state.typeOptions.map { it.id }.toSet())
        assertEquals(listOf("split"), state.copy(typeFilterId = "split").visibleItems.map { it.id })
        assertEquals(setOf("kept", "snoozed", "unsupported", "advisory"),
            state.copy(typeFilterId = "expense").visibleItems.map { it.id }.toSet())
        assertEquals(listOf("split"), state.copy(ledgerCategoryFilter = "Food › Market").visibleItems.map { it.id })
        assertEquals(listOf("split"), state.copy(query = "Returned").visibleItems.map { it.id })
        assertTrue(state.copy(query = "Raw refund").visibleItems.isEmpty())
        assertEquals(listOf("refund"), state.copy(ledgerCategoryFilter = "Home").visibleItems.map { it.id })
        assertEquals(25.0, state.visibleExpense, 0.001)
        assertEquals(3.0, state.visibleIncome, 0.001)
        assertEquals(12.0, state.copy(typeFilterId = "split").visibleExpense, 0.001)
        assertEquals(17.0, document.accountBalances(today.toString()).getValue("cash"), 0.001)
        val homeRefund = projection.homeState.recentItems.single { it.id == "refund" }
        assertEquals("Επιστροφή χρημάτων", homeRefund.reviewedClassificationLabel)
        assertEquals(-10.0, homeRefund.amount, 0.001)
        val refined = projectCanonicalProduct(document, today,
            previous = projection.copy(activityState = state.copy(typeFilterId = "split")))
        assertEquals("split", refined.activityState.typeFilterId)
        assertEquals(listOf("split"), refined.activityState.visibleItems.map { it.id })
        assertEquals(-40.0, refined.activityState.items.single { it.id == "split" }.amount, 0.001)
    }

    @Test
    fun canonicalLegacyOverrideProvenanceAndDuplicateSeedRowsStayInActivity() {
        // Web effectiveLegacyTransactions preserves source rows even with
        // repeated ids, while review override identity must remain visible.
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
              "transactions":[
                {"id":"duplicated","date":"2026-10-20","type":"expense","amount":5,
                 "accountId":"cash","note":"Αρχική εγγραφή","category":"Τρόφιμα"},
                {"id":"duplicated","date":"2026-10-20","type":"expense","amount":5,
                 "accountId":"cash","note":"Δεύτερη εγγραφή","category":"Τρόφιμα"},
                {"id":"normal","date":"2026-10-19","type":"income","amount":40,
                 "accountId":"cash","note":"Μισθός","category":"Μισθός"}
              ]},"state":{"overrides":{
                "duplicated":{"id":"duplicated","date":"2026-10-20","type":"expense",
                  "amount":5,"accountId":"cash","note":"Νεότερη ταξινόμηση",
                  "category":"Τρόφιμα"}
              },"events":[{"id":"new","date":"2026-10-21","kind":"income",
                "amount":1,"note":"Έσοδο"}]}}
        """.trimIndent()).jsonObject)
        val activity = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21)).activityState
        val duplicates = activity.items.filter { it.id == "duplicated" }
        assertEquals(2, duplicates.size)
        assertTrue(duplicates.all { it.isLegacyTransaction && it.isLegacyOverridden })
        assertTrue(duplicates.all { it.legacyHistoryLabel() == "Ιστορικό · override" })
        assertTrue(activity.items.first { it.id == "normal" }.isLegacyTransaction)
        assertFalse(activity.items.first { it.id == "normal" }.isLegacyOverridden)
        assertFalse(activity.items.first { it.id == "new" }.isLegacyTransaction)
        assertEquals(4, activity.items.size)
    }

    @Test
    fun realJsonLegacyAndEventSearchMatchesWebNotesAndTaxonomyOnly() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash",
                "name":"Ιδιωτικός λογαριασμός"}],
              "transactions":[{"id":"legacy","date":"2026-10-21",
                "type":"expense","amount":12,"accountId":"cash",
                "category":"Τρόφιμα","note":"Πρωινό σνακ"}]},
             "state":{"events":[{"id":"event","date":"2026-10-20",
                "kind":"expense","amount":7,"category":"Μεταφορές",
                "note":"Εισιτήριο πορθμείου",
                "legs":[{"accountId":"cash","amount":-7}]}]}}
        """.trimIndent()).jsonObject)
        val state = projectCanonicalProduct(document, LocalDate.of(2026, 10, 21)).activityState
        assertEquals(listOf("legacy"),
            state.copy(query = "Πρωινό").visibleItems.map { it.id })
        assertEquals(listOf("event"),
            state.copy(query = "πορθμείου").visibleItems.map { it.id })
        assertEquals(listOf("event"),
            state.copy(query = "Μεταφορές").visibleItems.map { it.id })
        assertTrue(state.copy(query = "Ιδιωτικός λογαριασμός").visibleItems.isEmpty())
        assertTrue(state.copy(query = "2026-10-21").visibleItems.isEmpty())
        assertEquals(2, state.webLedgerItems.size)
        assertEquals(2, state.visibleItems.size)
    }

    @Test
    fun canonicalDocument_projectsAcrossAllProductDestinations() {
        val projection = projectCanonicalProduct(
            document = canonicalFixture(),
            today = LocalDate.of(2026, 8, 23),
        )

        assertEquals(2, projection.homeState.accounts.size)
        assertEquals(1_155.0, projection.homeState.accounts.first { it.id == "acc-main" }.balance, 0.001)
        // Secondary account rows do not build or display Home chart series.
        assertTrue(projection.homeState.accounts.first { it.id == "acc-main" }.balanceTrend.isEmpty())
        assertEquals(200.0, projection.homeState.monthFlow.income, 0.001)
        assertEquals(155.0, projection.homeState.monthFlow.expense, 0.001)
        assertEquals(800.0, projection.homeState.monthFlow.budget, 0.001)

        assertTrue(projection.activityState.items.any { it.id == "tx-exp" && it.amount == -120.0 })
        assertTrue(projection.activityState.items.any {
            it.id == "evt-transfer" &&
                it.kind == ActivityKind.TRANSFER &&
                it.canonicalKind == "transfer" &&
                it.typeLabel == "Μεταφορά"
        })
        assertFalse(projection.activityState.items.any { it.id == "tx-deleted" })

        assertEquals(1_155.0, projection.moneyState.accounts.first { it.id == "acc-main" }.balance, 0.001)
        assertEquals(540.0, projection.moneyState.savingsCurrent, 0.001)
        assertNull(projection.moneyState.savingsGoal)
        assertTrue(projection.moneyState.loans.isEmpty())
        assertTrue(projection.moneyState.lendingItems.isEmpty())
        assertEquals("", projection.moneyState.savingsPlan.targetAmountText)
        assertEquals("", projection.moneyState.savingsPlan.targetDateLabel)
        assertEquals("", projection.moneyState.savingsPlan.monthlyContributionText)

        assertEquals("800", projection.planState.budget.monthlyLimitText)
        assertEquals(1_695.0, projection.planState.forecastStartBalance, 0.001)
        assertEquals(1_695.0, projection.planState.forecastEndBalance, 0.001)
        assertEquals(155.0, projection.planState.budgetSpent, 0.001)
        assertTrue(projection.planState.budgetMonthLabel.contains("2026"))
        assertTrue(projection.planState.categoryBudgets.isEmpty())
        assertTrue(projection.planState.rules.isEmpty())
        assertEquals(listOf(30, 60, 90), projection.planState.forecastWindows.map { it.days })
        assertEquals(0.0, projection.planState.forecastWindows.first().balanceDeltaFromThirtyDays, 0.001)
        assertTrue(projection.planState.forecastWindows.all { it.expectedOutflow >= 0.0 })
        projection.planState.items.forEach { item ->
            assertEquals("", item.category)
            assertEquals("", item.accountLabel)
            assertEquals("", item.note)
        }

        val august = projection.insightsState.monthlyTrend.last()
        assertEquals(200.0, august.income, 0.001)
        assertEquals(155.0, august.expense, 0.001)
        assertEquals("Τρόφιμα", projection.insightsState.categories.first().name)
    }

    @Test
    fun homeAttentionAndWalletAvailability_keepCanonicalSourceFacts() {
        val document = CanonicalFinanceDocument(
            Json.parseToJsonElement(
                """
                {
                  "seed": {
                    "accounts": [
                      {"id":"daily","name":"Καθημερινός","kind":"bank"},
                      {"id":"reserve","name":"Αποθεματικό","kind":"bank","excludeFromAvailable":true}
                    ],
                    "snapshots": [{"date":"2026-09-01","balances":{"daily":900,"reserve":500}}]
                  },
                  "state": {
                    "scheduled": [
                      {"id":"bill","dueDate":"2026-09-13","kind":"expense","amount":86.4,"note":"Ρεύμα","accountId":"daily","status":"pending"}
                    ]
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )

        val projection = projectCanonicalProduct(document, LocalDate.of(2026, 9, 13))
        val attention = projection.homeState.attentionItems.single()
        val accounts = projection.moneyState.accounts

        assertEquals("Καθημερινός", attention.sourceLabel)
        assertEquals("13 Σεπ", attention.dueDateLabel)
        assertEquals(-86.4, attention.amount!!, 0.001)
        assertFalse(accounts.first { it.id == "daily" }.excludeFromAvailable)
        assertTrue(accounts.first { it.id == "reserve" }.excludeFromAvailable)
        assertEquals("bank", accounts.first { it.id == "reserve" }.canonicalKind)
        assertEquals("2026-09-13", projection.moneyState.asOfDate)
    }

    @Test
    fun homeAttentionIncludesEveryDueExpenseInOldestFirstOrder() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {
              "seed": {"accounts": [{"id":"daily","name":"Daily","kind":"bank"}]},
              "state": {"scheduled":[
                {"id":"today","dueDate":"2026-09-13","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"older","dueDate":"2026-09-09","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"yesterday","dueDate":"2026-09-12","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"oldest","dueDate":"2026-09-01","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"middle","dueDate":"2026-09-10","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"future","dueDate":"2026-09-14","kind":"expense","amount":10,"accountId":"daily","status":"pending"},
                {"id":"income","dueDate":"2026-09-01","kind":"income","amount":10,"accountId":"daily","status":"pending"},
                {"id":"completed","dueDate":"2026-09-01","kind":"expense","amount":10,"accountId":"daily","status":"completed"}
              ]}
            }
        """.trimIndent()).jsonObject)
        val home = projectCanonicalProduct(document, LocalDate.of(2026, 9, 13)).homeState
        assertEquals(listOf("oldest", "older", "middle", "yesterday", "today"), home.attentionItems.map { it.id })
        assertEquals("today", home.uniqueAttention("today")?.id)
        assertEquals("Σήμερα", home.attentionItems.last().dueLabel)
        assertEquals(null, home.uniqueAttention("future"))
    }

    @Test
    fun homeUsesAccountMetadataNotHardcodedIdsAndIncludesCustomAccountsOnlyAsSecondary() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[
            {"id":"wallet","kind":"cash","cashRole":"daily","name":"Cash"},
            {"id":"bank-main","kind":"bank","bankAccountCategory":"current","name":"Current"},
            {"id":"save","kind":"bank","bankAccountCategory":"savings","name":"Savings"}
          ],"snapshots":[{"date":"2026-10-01","balances":{
            "wallet":100,"bank-main":200,"save":300,"reserve":400,"extra":500
          }}]},
          "state":{"settings":{
            "accountOverrides":{"bank-main":{"bankAccountCategory":"payroll"}},
            "customAccounts":[
              {"id":"reserve","name":"Καβάτζα","kind":"cash","cashRole":"reserve"},
              {"id":"extra","name":"Other bank","kind":"bank","bankAccountCategory":"current"}
            ],
            "savingsTargetRate":0.15
          },"savingsGoals":[{"id":"goal","name":"Στόχος","targetAmount":1000}]}}
        """.trimIndent()).jsonObject)
        val projected = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 14))
        assertEquals(listOf("wallet", "bank-main", "save", "reserve", "extra"),
            projected.homeState.accounts.map { it.id })
        assertEquals(300.0, projected.homeState.liquidTotal, 0.001)
        assertEquals(1000.0, projected.homeState.accounts[2].savingsTarget ?: 0.0, 0.001)
        assertTrue(projected.homeState.accounts[2].previousMonthTrend.isNotEmpty())
        assertEquals(300.0, projected.moneyState.savingsCurrent, 0.001)
    }


    @Test
    fun homeProviderIdentityUsesWebProviderIdNotAccountIdGuessing() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[
              {"id":"salary-custom-42","name":"Salary","kind":"bank","providerId":"piraeus","bankAccountCategory":"payroll"}
          ],"snapshots":[{"date":"2026-10-01","balances":{"salary-custom-42":320}}]},
          "state":{}}
        """.trimIndent()).jsonObject)
        val account = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 14))
            .homeState.accounts.single()
        assertEquals("piraeus", account.providerId)
        assertEquals("Τράπεζα Πειραιώς", account.institution)
        val walletAccount = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 14))
            .moneyState.accounts.single()
        assertEquals(account.name, walletAccount.name)
        assertEquals(account.balance, walletAccount.balance, 0.001)
        assertEquals(account.institution, walletAccount.institution)
        assertEquals(HomePrimaryRole.PAYROLL, account.primaryRole)
    }

    @Test
    fun multipleSavingsGoalsDoNotArbitrarilySelectOne() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[
              {"id":"wallet","kind":"cash","cashRole":"daily","name":"Cash"},
              {"id":"save","kind":"bank","bankAccountCategory":"savings","name":"Savings"}
            ],"snapshots":[{"date":"2026-10-01","balances":{"wallet":100,"save":300}}]},
           "state":{"savingsGoals":[
             {"id":"a","name":"First","targetAmount":1000},
             {"id":"b","name":"Second","targetAmount":2000}
           ]}}
        """.trimIndent()).jsonObject)
        val view = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 14))
        assertNull(view.homeState.accounts.first { it.id == "save" }.savingsTarget)
    }

    @Test
    fun semanticHomeNeverSubstitutesOtherBankForAbsentPayroll() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[
              {"id":"cash","kind":"cash","cashRole":"daily","name":"Cash"},
              {"id":"other","kind":"bank","bankAccountCategory":"current","name":"Other"},
              {"id":"save","kind":"bank","bankAccountCategory":"savings","name":"Savings"}
            ],"snapshots":[{"date":"2026-10-01","balances":{"cash":20,"other":9000,"save":8000}}]},
           "state":{}}
        """.trimIndent()).jsonObject)
        val view = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 14))
        assertEquals(20.0, view.homeState.liquidTotal, 0.001)
        assertEquals(listOf("cash", "save", "other"), view.homeState.accounts.map { it.id })
        assertNull(view.homeState.accounts.first { it.id == "other" }.primaryRole)
    }
    @Test
    fun reprojection_preservesEphemeralUiChoicesButReplacesFinanceData() {
        val original = projectCanonicalProduct(canonicalFixture(), LocalDate.of(2026, 8, 23))
        val previous = original.copy(
            homeState = original.homeState.copy(amountsVisible = true),
            activityState = original.activityState.copy(query = "καφ", selectedId = "evt-exp",
                filter = ActivityFilter.EXPENSE, accountFilterId = "acc-main",
                ledgerCategoryFilter = "Τρόφιμα", ledgerDateFrom = "2026-08-02", ledgerDateTo = "2026-08-22",
                typeFilterId = "card_purchase",
                categoryFilter = "Τρόφιμα", dateFrom = "2026-08-01", dateTo = "2026-08-23"),
        )

        val refreshed = projectCanonicalProduct(
            document = canonicalFixture(),
            today = LocalDate.of(2026, 8, 23),
            previous = previous,
        )

        assertTrue(refreshed.homeState.amountsVisible)
        assertEquals("καφ", refreshed.activityState.query)
        assertEquals("evt-exp", refreshed.activityState.selectedId)
        assertEquals(ActivityFilter.EXPENSE, refreshed.activityState.filter)
        assertEquals("acc-main", refreshed.activityState.accountFilterId)
        assertEquals("Τρόφιμα", refreshed.activityState.ledgerCategoryFilter)
        assertEquals("2026-08-02", refreshed.activityState.ledgerDateFrom)
        assertEquals("2026-08-22", refreshed.activityState.ledgerDateTo)
        assertNull(refreshed.activityState.typeFilterId)
        assertEquals("Τρόφιμα", refreshed.activityState.categoryFilter)
        assertEquals("2026-08-01", refreshed.activityState.dateFrom)
        assertEquals("2026-08-23", refreshed.activityState.dateTo)
    }


    @Test
    fun cardPurchaseFilterSurvivesSyncReprojectionAndRemainsInLedger() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"payroll","kind":"bank","name":"Μισθοδοσία"}]},
             "state":{"events":[
               {"id":"payroll-expense","kind":"expense","date":"2026-11-12","amount":3,
                "accountId":"payroll","note":"Καφές"},
               {"id":"credit-purchase","kind":"card_purchase","date":"2026-11-12","amount":9,
                "cardId":"credit-one","note":"Αγορά","creditDelta":-9,
                "legs":[{"accountId":"credit-card","amount":-9}]},
               {"id":"credit-payment","kind":"card_payment","date":"2026-11-12","amount":4,
                "cardId":"credit-one","fromAccountId":"payroll","creditDelta":4,
                "legs":[{"accountId":"payroll","amount":-4},
                        {"accountId":"credit-card","amount":4}]}
             ],"cards":[{"id":"credit-one","bankId":"bank","nickname":"Κάρτα",
                          "kind":"credit","network":"visa","active":true}]}}
        """.trimIndent()).jsonObject)
        val initial = projectCanonicalProduct(document, LocalDate.of(2026, 11, 12))
        val filtered = initial.activityState.copy(typeFilterId = "card_purchase")
        assertEquals(listOf("credit-purchase"), filtered.visibleItems.map { it.id })
        val refreshed = projectCanonicalProduct(
            document, LocalDate.of(2026, 11, 12),
            previous = initial.copy(activityState = filtered),
        )
        assertEquals("card_purchase", refreshed.activityState.typeFilterId)
        assertEquals(listOf("credit-purchase"), refreshed.activityState.visibleItems.map { it.id })
        assertEquals(9.0, refreshed.activityState.visibleExpense, 0.001)

        // A card payoff is visible and filterable, but it settles a liability;
        // the purchase is the expense. A later projection must preserve both
        // distinct card-kind filters without manufacturing another expense.
        assertEquals(
            setOf("payroll-expense", "credit-purchase", "credit-payment"),
            initial.activityState.items.map { it.id }.toSet(),
        )
        assertEquals(12.0, initial.activityState.monthOverview!!.expense, 0.001)
        val paymentFiltered = initial.activityState.copy(typeFilterId = "card_payment")
        assertEquals(listOf("credit-payment"), paymentFiltered.visibleItems.map { it.id })
        val paymentRefreshed = projectCanonicalProduct(
            document, LocalDate.of(2026, 11, 12),
            previous = initial.copy(activityState = paymentFiltered),
        )
        assertEquals("card_payment", paymentRefreshed.activityState.typeFilterId)
        assertEquals(
            listOf("credit-payment"),
            paymentRefreshed.activityState.visibleItems.map { it.id },
        )
        assertEquals(12.0, paymentRefreshed.activityState.monthOverview!!.expense, 0.001)
    }

    @Test
    fun explicitDescriptionsAndVerifiedCreditContextPreserveHistoryAndCashSemantics() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","name":"Μετρητά","kind":"cash"}],
              "transactions":[{"id":"legacy","date":"2026-11-12","type":"expense","amount":2,
                "accountId":"cash","category":"Pay & Save","note":""}]},
             "state":{"counterparties":[{"id":"shop","kind":"merchant","displayName":"Shop"}],
               "cards":[{"id":"active","kind":"credit","nickname":"Active","createdAt":"2026-01-01","active":true},
                   {"id":"archived","kind":"credit","nickname":"Archived","createdAt":"2026-02-01","active":false}],
               "events":[
                 {"id":"ordinary","kind":"expense","date":"2026-11-12","amount":5,"note":"","category":"Food",
                  "counterpartyId":"shop","legs":[{"accountId":"cash","amount":-5}]},
                 {"id":"purchase","kind":"card_purchase","date":"2026-11-12","amount":10,"cardId":"active",
                  "note":"Έξοδο","legs":[{"accountId":"credit-card","amount":-10}]},
                 {"id":"payoff","kind":"card_payment","date":"2026-11-12","amount":4,"cardId":"active",
                  "legs":[{"accountId":"cash","amount":-4},{"accountId":"credit-card","amount":4}]},
                 {"id":"historical","kind":"card_purchase","date":"2026-11-11","amount":3,"cardId":"archived"},
                 {"id":"missing","kind":"card_purchase","date":"2026-11-11","amount":2,"cardId":"unknown"},
                 {"id":"loan","kind":"card_payment","date":"2026-11-11","amount":1,"loanId":"loan-one","cardId":"active"}
             ]}}
        """.trimIndent()).jsonObject)
        val projection = projectCanonicalProduct(document, LocalDate.of(2026, 11, 12))
        val state = projection.activityState
        val rows = state.items.associateBy { it.id }
        assertEquals("Shop", rows.getValue("ordinary").nativeLedgerDisplayTitle())
        assertEquals("", rows.getValue("ordinary").note)
        assertEquals("Αποταμίευση", rows.getValue("legacy").nativeLedgerDisplayTitle())
        assertEquals("Έξοδο", rows.getValue("purchase").nativeLedgerDisplayTitle())
        assertEquals("active", rows.getValue("purchase").creditContextCardId)
        assertEquals("active", rows.getValue("payoff").creditContextCardId)
        assertEquals("Archived", rows.getValue("historical").creditContextLabel)
        assertNull(rows.getValue("historical").creditContextCardId)
        assertNull(rows.getValue("missing").creditContextCardId)
        assertNull(rows.getValue("loan").creditContextCardId)
        assertEquals("Ιστορική πληρωμή δανείου (παλιά καταχώριση)", rows.getValue("loan").creditContextLabel)
        assertEquals(listOf("ordinary"), state.copy(query = "Shop").visibleItems.map { it.id })
        assertEquals(setOf("purchase", "payoff"), state.copy(query = "Active").visibleItems.map { it.id }.toSet())
        assertFalse(state.canMutateCurrentActivity("purchase", false))
        assertFalse(state.canMutateCurrentActivity("loan", false))
        assertEquals(state, reduceActivity(state, ActivityAction.Delete("purchase")))
        assertEquals(state, reduceActivity(state, ActivityAction.SaveEdit("loan", "changed", "Food")))
        assertEquals(20.0, state.visibleExpense, 0.001)
        assertEquals("Shop", projection.homeState.recentItems.single { it.id == "ordinary" }.title)
    }

    @Test
    fun everyCategoryDrillDown_reconcilesToItsCanonicalTotal() {
        val projection = projectCanonicalProduct(canonicalFixture(), LocalDate.of(2026, 8, 23))
        projection.insightsState.categories.forEach { category ->
            val rows = projection.activityState.forCategory(category.name,
                projection.insightsState.categoryStartDate, projection.insightsState.categoryEndDate).visibleItems
            assertEquals(category.amount, -rows.sumOf { it.amount }, 0.001)
            assertTrue(rows.all { it.rawDate in "2026-08-01".."2026-08-23" })
        }
    }

    @Test
    fun emptyCanonicalData_projectsToUsableFirstUseStates() {
        val empty = CanonicalFinanceDocument(
            Json.parseToJsonElement("""{"seed":{},"state":{}}""").jsonObject,
        )

        val projection = projectCanonicalProduct(
            document = empty,
            today = LocalDate.of(2026, 9, 2),
        )

        assertTrue(projection.homeState.accounts.isEmpty())
        assertTrue(projection.activityState.items.isEmpty())
        assertTrue(projection.moneyState.accounts.isEmpty())
        assertTrue(projection.moneyState.loans.isEmpty())
        assertTrue(projection.moneyState.lendingItems.isEmpty())
        assertTrue(projection.planState.categoryBudgets.isEmpty())
        assertTrue(projection.planState.rules.isEmpty())
        assertTrue(projection.planState.forecastWindows.isEmpty())
        assertTrue(projection.insightsState.categories.isEmpty())
        assertEquals(0.0, projection.homeState.monthFlow.income, 0.001)
        assertEquals(0.0, projection.homeState.monthFlow.expense, 0.001)
    }
    @Test
    fun mixedFundingExpenseAppearsInCreditActivityWithOnlyCreditShareAndStableStatementLink() {
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}]},
             "state":{"cards":[{"id":"card-A","kind":"credit","active":true,
                                 "nickname":"Main credit"}],
               "creditStatements":[{"id":"statement-A","cardId":"card-A",
                   "openDate":"2026-09-26","closeDate":"2026-10-25",
                   "dueDate":"2026-11-05","boundaryRule":"next-cycle"}],
               "events":[
                 {"id":"credit-split","date":"2026-10-20","kind":"expense",
                   "note":"Mixed 100 euro purchase","cardId":"card-A",
                   "statementId":"statement-A","amount":100,
                   "creditDelta":-40,"funding":[
                     {"kind":"account","sourceId":"cash","amount":60},{"kind":"credit","sourceId":"card-A","amount":40}]},
                 {"id":"cash-only","date":"2026-10-21","kind":"expense",
                   "cardId":"card-A","statementId":"statement-A","amount":30,
                   "creditDelta":-30}
               ]}}
        """.trimIndent()).jsonObject)
        val before = doc.raw
        val projected = projectCanonicalProduct(doc, LocalDate.of(2026, 10, 22))
        val activity = projected.activityState.items.single { it.id == "credit-split" }
        assertEquals(listOf(60.0, 40.0), activity.fundingSources.map { it.amount })
        assertEquals(listOf("Cash", "Main credit"), activity.fundingSources.map { it.label })
        val card = projected.moneyState.cards.single { it.id == "card-A" }
        assertEquals(listOf("credit-split"), card.activity.map { it.id })
        assertEquals(-40.0, card.activity.single().amount, 0.001)
        assertEquals(app.myfinhub.android.feature.money.MoneyCardActivityKind.PURCHASE,
            card.activity.single().kind)
        val statement = projected.moneyState.creditStatementsByCard
            .getValue("card-A").single()
        assertTrue(statement.sourceIntegrityValid)
        assertEquals(40.0, statement.purchaseTotal, 0.001)
        val linked = app.myfinhub.android.feature.money.canonicalStatementLinkedRows(
            statement, card.activity, mapOf("credit-split" to 1),
        )
        assertEquals("credit-split", linked.single().openActivityId)
        assertEquals(-40.0, linked.single().amount ?: Double.NaN, 0.001)
        assertEquals(before, doc.raw)
    }

}

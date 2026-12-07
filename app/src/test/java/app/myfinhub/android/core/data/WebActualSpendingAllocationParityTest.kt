package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic source vectors from Web #701 @ 9672b12. No live data or write contract. */
class WebActualSpendingAllocationParityTest {
    private fun document(json: String) = CanonicalFinanceDocument(Json.parseToJsonElement(json).jsonObject)

    @Test fun groupedPaymentLegsAndDatedRepaymentAreNotIncomeOrSpending() {
        val doc = document("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"payroll","kind":"bank"}],
              "snapshots":[{"date":"2026-10-01","balances":{"cash":100,"payroll":100}}]},
             "state":{"events":[
              {"id":"same","kind":"transfer","sharedPurchaseGroupId":"same","date":"2026-10-02",
               "amount":2.5,"legs":[{"accountId":"cash","amount":-2.5},{"accountId":"cash","amount":2.5}]},
              {"id":"own","kind":"expense","sharedPurchaseGroupId":"same","date":"2026-10-02",
               "amount":2.5,"category":"Τρόφιμα","legs":[{"accountId":"cash","amount":-2.5}]},
              {"id":"different","kind":"transfer","sharedPurchaseGroupId":"different","date":"2026-10-03",
               "amount":5,"legs":[{"accountId":"cash","amount":-5},{"accountId":"payroll","amount":5}]},
              {"id":"advance","kind":"lending","sharedPurchaseGroupId":"advance","date":"2026-10-04",
               "amount":20,"person":"A","receivableDelta":20,"legs":[{"accountId":"cash","amount":-20}]},
              {"id":"partial","kind":"repayment","repaymentForEventId":"advance","date":"2026-10-05",
               "amount":7,"person":"A","receivableDelta":-7,"legs":[{"accountId":"payroll","amount":7}]},
              {"id":"full","kind":"repayment","repaymentForEventId":"advance","date":"2026-10-20",
               "amount":13,"person":"A","receivableDelta":-13,"legs":[{"accountId":"payroll","amount":13}]}
             ]}}
        """.trimIndent())
        val original = doc.raw
        val cutoff = "2026-10-05"
        assertEquals(2.5, doc.monthlyFlow("2026-10", cutoff).expense, 0.00001)
        assertEquals(0.0, doc.monthlyFlow("2026-10", cutoff).income, 0.00001)
        assertEquals(mapOf("Τρόφιμα" to 2.5), doc.categoryBudgetSpending("2026-10", cutoff))
        assertEquals(listOf("own"), doc.expenseAllocationsForMonth("2026-10", cutoff).map { it.sourceId })
        assertEquals(72.5, doc.accountBalances(cutoff).getValue("cash"), 0.00001)
        assertEquals(112.0, doc.accountBalances(cutoff).getValue("payroll"), 0.00001)
        assertEquals(13.0, doc.receivableOutstanding(cutoff), 0.00001)
        assertEquals(0.0, doc.receivableOutstanding("2026-10-20"), 0.00001)
        assertEquals(original, doc.raw)
    }

    @Test fun confirmedSignedComponentsResolveOnlyUnambiguousHistoricalAliases() {
        val doc = document("""
            {"seed":{"transactions":[
              {"id":"split","date":"2026-10-02","type":"expense","amount":40,"category":"Old","note":"Mixed"},
              {"id":"kept","date":"2026-10-03","type":"expense","amount":10,"category":"Old","subcategory":"Market"},
              {"id":"recategorized","date":"2026-10-04","type":"expense","amount":5,"category":"Old","subcategory":"Market"}
            ]},"state":{"settings":{"categoryIdentities":{
              "a":{"id":"a","kind":"expense","label":"Food","aliases":["Old"]},
              "b":{"id":"b","kind":"expense","label":"New parent","aliases":[]},
              "child":{"id":"child","kind":"expense","parentId":"b","parentAliases":["a"],"label":"Groceries","aliases":["Market"]}
            }},"reviewDecisions":{
              "split":{"status":"confirmed","semanticKind":"split","parts":[
                {"id":"a","category":"Old","subcategory":"Market","amount":25},
                {"id":"b","category":"Old","subcategory":"Market","kind":"refund","amount":5},
                {"id":"c","category":"Other","kind":"transfer","amount":10}
              ]},
              "kept":{"status":"kept","semanticKind":"refund","category":"Other"},
              "recategorized":{"status":"confirmed","semanticKind":"expense","category":"Other"}
            },"events":[
              {"id":"card","date":"2026-10-05","kind":"card_purchase","amount":5,"category":"old","subcategory":"Market"},
              {"id":"refund","date":"2026-10-06","kind":"refund","amount":5,"category":"Food","subcategory":"Groceries"},
              {"id":"payment","date":"2026-10-07","kind":"card_payment","amount":55,"category":"Food"},
              {"id":"future","date":"2026-10-30","kind":"expense","amount":999,"category":"Food"}
            ]}}
        """.trimIndent())
        val cutoff = "2026-10-07"
        val rows = doc.expenseAllocationsForMonth("2026-10", cutoff)
        assertEquals(listOf(2500L,-500L,1000L,500L,500L,-500L), rows.map { it.cents })
        assertEquals(mapOf("Food" to 30.0,"Other" to 5.0), doc.categoryTotals("2026-10", cutoff))
        assertEquals(doc.categoryTotals("2026-10", cutoff), doc.categoryBudgetSpending("2026-10", cutoff))
        assertEquals(doc.categoryTotals("2026-10", cutoff), doc.categoryTotalsBetween("2026-10-01", cutoff))
        assertEquals(mapOf("food\u001fgroceries" to 30.0), doc.canonicalSubcategoryBudgetSpending("2026-10", cutoff))
        assertEquals(listOf("Food › Groceries" to 30.0,"Other" to 5.0),
            doc.canonicalReportSubcategoryTotals("2026-10", cutoff).map { it.name to it.value })
        assertEquals(35.0, doc.monthlyFlow("2026-10", cutoff).expense, 0.00001)
        assertNull(rows.single { it.sourceId == "recategorized" }.subcategory)
        assertEquals("Food", rows.single { it.sourceId == "kept" }.category)
    }

    @Test fun notesRemainAdvisoryAndExplicitCategoryDoesNotOverrideKeptDecision() {
        val doc = document("""
            {"seed":{"transactions":[
              {"id":"note","date":"2026-10-02","type":"expense","amount":5,"note":"Pay & Save","category":"Food"},
              {"id":"category","date":"2026-10-02","type":"expense","amount":7,"category":"Pay & Save"},
              {"id":"kept","date":"2026-10-03","type":"expense","amount":11,"category":"Pay & Save"},
              {"id":"confirmed","date":"2026-10-03","type":"expense","amount":13,"note":"Pay Save"},
              {"id":"unsupported","date":"2026-10-03","type":"expense","amount":17,"category":"Food"}
            ]},"state":{"reviewDecisions":{
              "kept":{"status":"kept","semanticKind":"saving_cash_offset"},
              "confirmed":{"status":"confirmed","semanticKind":"saving_cash_offset"},
              "unsupported":{"status":"confirmed","semanticKind":"lending"}
            }}}
        """.trimIndent())
        val flow = doc.canonicalOperationalMonthlyFlow("2026-10")
        assertEquals(33.0, flow.expense, 0.00001)
        assertEquals(20.0, flow.saving, 0.00001)
        assertEquals(flow, doc.monthlyFlow("2026-10"))
        assertEquals(setOf("category","confirmed"), doc.canonicalSavingsBreakdown("2026-10").rows.map { it.id }.toSet())
    }

    @Test fun fullCalendarMonthAndSignedDailyRangeDoNotCountImpossibleMonthEnd() {
        val doc = document("""
            {"seed":{"transactions":[
              {"id":"purchase","date":"2026-02-20","type":"expense","amount":12,"category":"Food"},
              {"id":"bad-legacy","date":"2026-02-30","type":"expense","amount":99,"category":"Food"}
            ]},"state":{"events":[
              {"id":"refund","date":"2026-02-28","kind":"refund","amount":5,"category":"Food"},
              {"id":"bad-event","date":"2026-02-31","kind":"expense","amount":100,"category":"Food"},
              {"id":"later","date":"2026-03-01","kind":"expense","amount":10,"category":"Food"}
            ]}}
        """.trimIndent())
        val month = doc.monthlyFlow("2026-02")
        assertEquals(7.0, month.expense, 0.001)
        assertEquals(5.0, month.refunds, 0.001)
        assertEquals(-7.0, month.net, 0.001)
        assertEquals(month, doc.flowBetween("2026-02-01", "2026-02-28"))
        assertEquals(mapOf("Food" to 7.0), doc.categoryBudgetSpending("2026-02"))
        assertEquals(mapOf("Food" to 7.0), doc.categoryTotals("2026-02"))
        val refundDay = doc.flowBetween("2026-02-28", "2026-02-28")
        assertEquals(0.0, refundDay.expense, 0.001)
        assertEquals(5.0, refundDay.net, 0.001)
        assertEquals(-5.0, doc.categoryContributionsBetween("2026-02-28", "2026-02-28").single().amount, 0.001)
        assertEquals(12.0, doc.canonicalReportExpenseCounterparties("2026-02").single().amount, 0.001)
    }

    @Test fun grossMerchantRankingUsesExplicitIdentityAndDistinctPartCategories() {
        val doc = document("""
            {"state":{"counterparties":[{"id":"m1","displayName":"Market One"},{"id":"m2","displayName":"Market One"}],
             "events":[
              {"id":"a","date":"2026-10-02","kind":"split","amount":7,"counterpartyId":"m1","note":"Other text",
               "parts":[{"id":"a","category":"Food","amount":3},{"id":"b","category":"Food","amount":1},
                        {"id":"c","category":"Home","amount":3}]},
              {"id":"b","date":"2026-10-03","kind":"expense","amount":5,"counterpartyId":"m2","category":"Food","note":"Market One"},
              {"id":"refund","date":"2026-10-04","kind":"refund","amount":1,"counterpartyId":"m1","category":"Food"}
             ]}}
        """.trimIndent())
        val rows = doc.canonicalReportExpenseCounterparties("2026-10")
        assertEquals(listOf(5.0,4.0,3.0), rows.map { it.amount })
        assertEquals(listOf("Food","Food","Home"), rows.map { it.category })
        assertTrue(rows.all { it.title == "Market One" && it.count == 1 })
        assertEquals(11.0, doc.monthlyFlow("2026-10").expense, 0.00001)
        assertEquals(12.0, rows.sumOf { it.amount }, 0.00001)
    }
}

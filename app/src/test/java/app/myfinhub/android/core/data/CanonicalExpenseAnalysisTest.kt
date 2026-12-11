package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalExpenseAnalysisTest {
    private val month = "2026-12"
    private val cutoff = "2026-12-09"
    private fun document(events: String, overrides: String = "") = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"}]},
         "state":{"settings":{"categoryIdentities":{
           "food":{"id":"food","kind":"expense","label":"Food","aliases":["Old food"]},
           "market":{"id":"market","kind":"expense","label":"Market","parentId":"shopping","parentAliases":["food"],"aliases":["Old market"],"retired":true},
           "shopping":{"id":"shopping","kind":"expense","label":"Shopping","aliases":[]}
         },"expenseAnalysis":{"categoryDefaults":{"food":"needs","market":"wants"},
           "overrides":[$overrides]}},"events":[$events]}}
    """.trimIndent()).jsonObject)

    @Test fun stableAliasDefaultsExplicitUnclassifiedAndDirectionalRefundsUseSignedCents() {
        val data = document("""
            {"id":"income","kind":"income","date":"2026-12-01","amount":100},
            {"id":"expense","kind":"expense","date":"2026-12-02","amount":20,"category":"Old food"},
            {"id":"split","kind":"split","date":"2026-12-02","amount":15,"parts":[
                {"id":"a","label":"Groceries","category":"Old food","subcategory":"Old market","amount":9.01},
                {"id":"b","label":"Other","category":"Food","amount":5.99}]},
            {"id":"refund","kind":"refund","date":"2026-12-03","amount":3,"category":"Food"},
            {"id":"known-refund","kind":"refund","date":"2026-12-03","amount":2,"category":"Food"},
            {"id":"saving","kind":"saving_cash_offset","date":"2026-12-04","amount":8,"savingAmount":8},
            {"id":"transfer","kind":"transfer","date":"2026-12-05","amount":30},
            {"id":"future","kind":"expense","date":"2026-12-10","amount":90,"category":"Food"}
        ""","""
            {"sourceId":"event:split","partId":"b","direction":"expense","classification":"unclassified"},
            {"sourceId":"event:refund","direction":"expense","classification":"needs"},
            {"sourceId":"event:known-refund","direction":"refund","classification":"wants"},
            {"sourceId":"event:deleted","direction":"expense","classification":"needs"}
        """)
        val before = data.raw
        val analysis = requireNotNull(data.canonicalExpenseAnalysis(month,cutoff))
        val totals = analysis.rows.associateBy { it.classification }
        assertEquals(20.0,totals.getValue(CanonicalExpenseClass.NEEDS).amount,0.001)
        assertEquals(7.01,totals.getValue(CanonicalExpenseClass.WANTS).amount,0.001)
        assertEquals(2.99,totals.getValue(CanonicalExpenseClass.UNCLASSIFIED).amount,0.001)
        assertEquals(30.0,analysis.netExpense,0.001)
        assertEquals(100.0,analysis.income,0.001)
        assertEquals(8.0,analysis.saving,0.001)
        assertEquals(0.08,analysis.savingRatio!!,0.001)
        assertEquals(0.2,totals.getValue(CanonicalExpenseClass.NEEDS).incomeRatio!!,0.001)
        assertEquals(setOf("a","b"),analysis.allocations.filter { it.sourceId=="event:split" }.mapNotNull { it.partId }.toSet())
        assertFalse(analysis.allocations.any { it.sourceId=="event:deleted" || it.sourceId=="event:future" })
        assertTrue(analysis.editingSupported)
        assertTrue(analysis.allocations.all { it.editable })
        assertEquals("Shopping › Market",analysis.categoryChoices.single { it.identityId=="market" }.label)
        assertEquals(CanonicalExpenseClass.WANTS,analysis.categoryChoices.single { it.identityId=="market" }.explicit)
        assertEquals(before,data.raw)
    }

    @Test fun ambiguousSourceDoesNotBorrowOverrideAndNoPositiveIncomeHasNoRatio() {
        val event = """{"id":"duplicate","kind":"expense","date":"2026-12-02","amount":5,"category":"Food"}"""
        val data = document("$event,$event",
            """{"sourceId":"event:duplicate","direction":"expense","classification":"needs"}""")
        val analysis = requireNotNull(data.canonicalExpenseAnalysis(month,cutoff))
        assertEquals(10.0,analysis.netExpense,0.001)
        assertTrue(analysis.allocations.all { it.classification==CanonicalExpenseClass.UNCLASSIFIED && !it.editable })
        assertTrue(analysis.rows.all { it.incomeRatio==null })
        assertNull(analysis.savingRatio)
        assertEquals(0.0,requireNotNull(data.canonicalExpenseAnalysis("2027-01",cutoff)).netExpense,0.001)
    }

    @Test fun categoryAndPostingNamespacesStayDistinctAndRefundCanMakeUnclassifiedNegative() {
        val data = document("""
            {"id":"x","kind":"refund","date":"2026-12-03","amount":5,"category":"Food"},
            {"id":"y","kind":"expense","date":"2026-12-03","amount":2,"category":"Food"}
        ""","""{"sourceId":"legacy:y","direction":"expense","classification":"wants"}""")
        val analysis = requireNotNull(data.canonicalExpenseAnalysis(month,cutoff))
        assertEquals(-3.0,analysis.netExpense,0.001)
        assertEquals(-5.0,analysis.rows.single { it.classification==CanonicalExpenseClass.UNCLASSIFIED }.amount,0.001)
        assertEquals(2.0,analysis.rows.single { it.classification==CanonicalExpenseClass.NEEDS }.amount,0.001)
    }
}

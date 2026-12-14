package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.UpsertOverallBudget
import app.myfinhub.android.core.data.DeleteCanonicalOverallBudget
import app.myfinhub.android.core.data.DeleteCategoryBudget
import app.myfinhub.android.core.data.SetCanonicalSavingsTargetRate
import app.myfinhub.android.core.data.webOverallBudgetStableId
import app.myfinhub.android.feature.plan.PlanUiState
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalBudgetActionFactoryTest {
    private val now = "2026-12-14T12:00:00Z"
    private fun document(rows: String = "") = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[],"transactions":[]},"state":{"settings":{"savingsTargetRate":0.2},
        "budgets":[$rows]}}
    """.trimIndent()).jsonObject)

    private fun factory(document: CanonicalFinanceDocument, month: String = "2026-10") =
        CanonicalBudgetActionFactory(document, PlanUiState(budgetSelectedMonthIso = month),
            fallbackMonth = { YearMonth.of(2026, 12) }, nowIso = { now })

    @Test fun overallBudgetUsesSelectedMonthAndStableId() {
        val data = document()
        val before = data.raw
        val mutation = factory(data).saveOverallBudget("100,25", "80") as UpsertOverallBudget
        assertEquals("2026-10", mutation.month)
        assertEquals(webOverallBudgetStableId("2026-10"), mutation.budgetId)
        assertEquals(100.25, mutation.amount, 0.0)
        assertEquals("2026-12", (factory(data, "bad").saveOverallBudget("100", "80") as UpsertOverallBudget).month)
        assertEquals(before, data.raw)
    }

    @Test fun rejectsNonfiniteAmountsInvalidThresholdAndAmbiguousRows() {
        val empty = factory(document())
        for (amount in listOf("NaN", "Infinity", "-1", "0", "")) {
            assertNull(empty.saveOverallBudget(amount, "80"))
        }
        assertNull(empty.saveOverallBudget("100", "100"))
        val row = """{"id":"overall","month":"2026-10","scope":"overall","amount":100,"alertThreshold":0.8}"""
        val duplicate = factory(document("$row,$row"))
        assertNull(duplicate.saveOverallBudget("200", "80"))
        assertNull(duplicate.deleteOverallBudget("overall"))
    }

    @Test fun deletionRetainsExactMonthScopeAndUniqueSource() {
        val rows = """{"id":"overall","month":"2026-10","scope":"overall","amount":100},
          {"id":"food","month":"2026-10","scope":"category","category":"Food","amount":50},
          {"id":"old","month":"2026-09","scope":"overall","amount":100}"""
        val actions = factory(document(rows))
        assertTrue(actions.deleteOverallBudget("overall") is DeleteCanonicalOverallBudget)
        assertTrue(actions.deleteCategoryBudget("food") is DeleteCategoryBudget)
        assertNull(actions.deleteOverallBudget("old"))
        assertNull(actions.deleteOverallBudget("food"))
        assertNull(actions.deleteCategoryBudget("overall"))
        assertNull(actions.deleteCategoryBudget(""))
    }

    @Test fun savingsRateRejectsNoOpAndInvalidValues() {
        val actions = factory(document())
        assertNull(actions.saveMonthlySavingsRate("20"))
        assertNull(actions.saveMonthlySavingsRate("NaN"))
        assertNull(actions.saveMonthlySavingsRate("101"))
        assertTrue(actions.saveMonthlySavingsRate("25,5") is SetCanonicalSavingsTargetRate)
    }
}

package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalFinanceMutation
import app.myfinhub.android.core.data.UpsertOverallBudget
import app.myfinhub.android.core.data.UpsertCategoryBudget
import app.myfinhub.android.core.data.UpsertCanonicalSubcategoryBudget
import app.myfinhub.android.core.data.DeleteCanonicalSubcategoryBudget
import app.myfinhub.android.core.data.webSubcategoryBudgetStableId
import app.myfinhub.android.core.data.webBudgetCategoryKey
import app.myfinhub.android.core.data.DeleteCategoryBudget
import app.myfinhub.android.core.data.DeleteCanonicalOverallBudget
import app.myfinhub.android.core.data.SetCanonicalSavingsTargetRate
import app.myfinhub.android.core.data.webCategoryBudgetStableId
import app.myfinhub.android.core.data.webOverallBudgetStableId
import app.myfinhub.android.core.data.settingsObject
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.plan.CategoryBudgetEditRequest
import app.myfinhub.android.feature.plan.SubcategoryBudgetEditRequest
import app.myfinhub.android.feature.plan.PlanUiState
import java.time.YearMonth
import kotlinx.serialization.json.JsonObject

/** Pure budget action preparation. The ViewModel retains launch guards and mutation execution. */
internal class CanonicalBudgetActionFactory(
    private val document: CanonicalFinanceDocument,
    private val planState: PlanUiState,
    private val fallbackMonth: () -> YearMonth,
    private val nowIso: () -> String,
) {
    private fun selectedBudgetMonth(): String =
        runCatching { YearMonth.parse(planState.budgetSelectedMonthIso).toString() }.getOrNull()
            ?: fallbackMonth().toString()

    fun saveMonthlySavingsRate(percentText: String): CanonicalFinanceMutation? {
        val value = percentText.replace(',', '.').toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return null
        val rate = value / 100.0
        val existing = document.settingsObject().number("savingsTargetRate")
        if (existing == rate) return null
        return SetCanonicalSavingsTargetRate(
            rate = rate,
            expectedRate = existing,
            nowIso = nowIso(),
        )
    }

    fun deleteOverallBudget(budgetId: String): CanonicalFinanceMutation? {
        if (budgetId.isBlank()) return null
        val month = selectedBudgetMonth()
        val all = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val candidates = all.filter { it.string("id") == budgetId }
        val current = candidates.singleOrNull() ?: return null
        if (current.string("scope") != "overall" || current.string("month") != month ||
            all.count { it.string("scope") == "overall" && it.string("month") == month } != 1
        ) return null
        return DeleteCanonicalOverallBudget(
            budgetId = budgetId, month = month,
            expected = current, nowIso = nowIso(),
        )
    }

    fun deleteCategoryBudget(budgetId: String): CanonicalFinanceMutation? {
        if (budgetId.isBlank()) return null
        val month = selectedBudgetMonth()
        val candidates = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }.filter { it.string("id") == budgetId }
        val current = candidates.singleOrNull() ?: return null
        if (current.string("scope") != "category" || current.string("month") != month) return null
        val category = current.string("category")?.takeIf { it.isNotBlank() } ?: return null
        return DeleteCategoryBudget(
            budgetId = budgetId,
            month = month,
            category = category,
            expected = current,
            nowIso = nowIso(),
        )
    }

    fun saveSubcategoryBudget(request: SubcategoryBudgetEditRequest): CanonicalFinanceMutation? {
        val category = request.category.trim()
        val subcategory = request.subcategory.trim()
        val amount = request.monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = request.alertThresholdText.toIntOrNull()
        if (category.isBlank() || subcategory.isBlank() || amount == null ||
            !amount.isFinite() || amount <= 0.0 || threshold == null || threshold !in 50..99) return null
        val knownSubs = planState.ruleSubcategories
        val month = selectedBudgetMonth()
        val rows = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val scoped = rows.filter {
            it.string("month") == month && it.string("scope") == "subcategory" &&
                webBudgetCategoryKey(it.string("category").orEmpty()) ==
                    webBudgetCategoryKey(category) &&
                webBudgetCategoryKey(it.string("subcategory").orEmpty()) ==
                    webBudgetCategoryKey(subcategory)
        }
        if (scoped.size > 1) return null
        val current = scoped.singleOrNull()
        if (request.budgetId == null) {
            if (current != null || category !in knownSubs ||
                subcategory !in knownSubs[category].orEmpty()) return null
        } else {
            if (current?.string("id") != request.budgetId) return null
        }
        return UpsertCanonicalSubcategoryBudget(
            budgetId = request.budgetId ?: webSubcategoryBudgetStableId(
                month, category, subcategory),
            month = month, category = category, subcategory = subcategory,
            amount = amount, alertThreshold = threshold, carryover = request.carryover,
            expected = current, nowIso = nowIso(),
        )
    }

    fun deleteSubcategoryBudget(budgetId: String): CanonicalFinanceMutation? {
        if (budgetId.isBlank()) return null
        val month = selectedBudgetMonth()
        val all = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
        val row = all.filter { it.string("id") == budgetId }.singleOrNull() ?: return null
        if (row.string("scope") != "subcategory" || row.string("month") != month) return null
        val category = row.string("category")?.takeIf(String::isNotBlank) ?: return null
        val subcategory = row.string("subcategory")?.takeIf(String::isNotBlank) ?: return null
        return DeleteCanonicalSubcategoryBudget(
            budgetId = budgetId, month = month,
            category = category, subcategory = subcategory,
            expected = row, nowIso = nowIso(),
        )
    }

    fun saveCategoryBudget(request: CategoryBudgetEditRequest): CanonicalFinanceMutation? {
        val category = request.category.trim()
        val amount = request.monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = request.alertThresholdText.toIntOrNull()
        if (category.isEmpty() || amount == null || !amount.isFinite() ||
            amount <= 0.0 || threshold == null || threshold !in 50..99) return null
        val month = selectedBudgetMonth()
        val matches = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
            .filter {
                it.string("month") == month && it.string("scope") == "category" &&
                    webBudgetCategoryKey(it.string("category").orEmpty()) ==
                        webBudgetCategoryKey(category)
            }
        if (matches.size > 1) return null
        val current = matches.singleOrNull()
        // New category budgets use the configured Web taxonomy, never a free-form
        // Android-only synthetic category. Existing historical rows retain their identity.
        if (request.budgetId == null &&
            planState.budgetCategories.isNotEmpty() &&
            category !in planState.budgetCategories
        ) return null
        // A new category must not silently overwrite an existing category.
        if (request.budgetId == null && current != null) return null
        if (request.budgetId != null && current?.string("id") != request.budgetId) return null
        return UpsertCategoryBudget(
            month = month, category = category, amount = amount,
            alertThreshold = threshold,
            budgetId = request.budgetId ?: webCategoryBudgetStableId(month, category),
            expected = current,
            nowIso = nowIso(),
        )
    }

    fun saveOverallBudget(monthlyLimitText: String, alertThresholdText: String): CanonicalFinanceMutation? {
        val amount = monthlyLimitText.replace(',', '.').toDoubleOrNull()
        val threshold = alertThresholdText.toIntOrNull()
        if (amount == null || !amount.isFinite() || amount <= 0.0 || threshold == null || threshold !in 50..99) return null

        val month = selectedBudgetMonth()
        val rows = document.state.array("budgets")
            .mapNotNull { it as? JsonObject }
            .filter { it.string("month") == month && it.string("scope") == "overall" }
        if (rows.size > 1) return null
        return UpsertOverallBudget(
                month = month,
                amount = amount,
                alertThreshold = threshold,
                budgetId = webOverallBudgetStableId(month),
                nowIso = nowIso(),
                expected = rows.singleOrNull(),
                enforceExpected = true,
            )
    }
}

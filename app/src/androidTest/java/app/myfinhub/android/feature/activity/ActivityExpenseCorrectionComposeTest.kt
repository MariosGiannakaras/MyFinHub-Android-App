package app.myfinhub.android.feature.activity

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.myfinhub.android.core.data.CanonicalExpenseCorrection
import app.myfinhub.android.core.data.CanonicalPurchaseFundingDraft
import app.myfinhub.android.designsystem.MyFinHubTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ActivityExpenseCorrectionComposeTest {
    @get:Rule val rule = createComposeRule()

    private val original = Json.parseToJsonElement("""
        {"id":"purchase","kind":"expense","date":"2026-10-20","note":"Αγορά",
         "amount":20,"category":"Τρόφιμα","accountId":"cash","cardId":"visa","creditDelta":-7.65,
         "funding":[{"kind":"account","sourceId":"cash","amount":12.35},
                    {"kind":"credit","sourceId":"visa","amount":7.65}],
         "legs":[{"accountId":"cash","amount":-12.35},{"accountId":"credit-card","amount":-7.65}],
         "source":"user","createdAt":"2026-10-20T08:00:00Z","updatedAt":"2026-10-20T08:00:00Z"}
    """.trimIndent()).jsonObject

    private val item = ActivityItem(
        id = "purchase", dateLabel = "20 Οκτ", kind = ActivityKind.EXPENSE,
        title = "Αγορά", subtitle = "Αγορά", amount = -20.0,
        accountLabel = "Μετρητά + Πιστωτική", category = "Τρόφιμα", rawDate = "2026-10-20",
        accountId = "cash", cardId = "visa",
        expenseCorrectionSnapshot = original,
        fundingSources = listOf(ActivityFundingSource("Μετρητά", 12.35),
            ActivityFundingSource("Πιστωτική", 7.65)),
    )
    private val choices = listOf("account:cash" to "Μετρητά", "credit:visa" to "Πιστωτική")

    @Test fun exactSourceCorrectionUsesTheOriginalSnapshotAndDisallowsFractionalCents() {
        val writes = mutableListOf<CanonicalExpenseCorrection>()
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = item, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected financial correction") },
                onSaved = {}, expenseFundingChoices = choices,
                onSaveExpense = { _, _, _, _, correction -> writes += correction },
            )
        } }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        val field = rule.onNodeWithTag("activity_expense_funding_amount_1")
        field.performScrollTo().performTextReplacement("9,751")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        field.performTextReplacement("9,75")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, writes.size)
            assertEquals(original, writes.single().expected)
            assertEquals(listOf(CanonicalPurchaseFundingDraft("account", "cash", 12.35),
                CanonicalPurchaseFundingDraft("credit", "visa", 9.75)), writes.single().sources)
        }
    }

    @Test fun aRejectedCorrectionUnlocksSaveWithoutFalselyNavigatingAway() {
        val completed = mutableStateOf(0L)
        var saves = 0
        var navigations = 0
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = item, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("Expected financial correction") },
                onSaved = { navigations++ }, expenseFundingChoices = choices,
                expenseCorrectionCompletion = completed.value,
                onSaveExpense = { _, _, _, _, _ -> saves++ },
            )
        } }
        rule.onNodeWithTag("activity_expense_funding_amount_0").performScrollTo().performTextReplacement("13,35")
        rule.onNodeWithText("Αποθήκευση αλλαγών").performClick()
        rule.runOnIdle { completed.value++ }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(1, saves)
            assertEquals(0, navigations)
        }
    }

    @Test fun refreshedEventCannotRetargetAnOpenCorrection() {
        val current = mutableStateOf(item)
        rule.setContent { MyFinHubTheme {
            ActivityEditScreen(
                item = current.value, categoryOptions = emptyList(),
                mutationInFlight = false, mutationBlocked = false,
                onBack = {}, onSave = { _, _, _, _, _ -> error("No write expected") },
                onSaved = {}, expenseFundingChoices = choices,
                onSaveExpense = { _, _, _, _, _ -> error("Stale write") },
            )
        } }
        rule.onNodeWithTag("activity_expense_funding_amount_0").performScrollTo().performTextReplacement("13,35")
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsEnabled()
        rule.runOnIdle {
            current.value = item.copy(expenseCorrectionSnapshot = JsonObject(original +
                ("updatedAt" to JsonPrimitive("2026-10-20T09:00:00Z"))))
        }
        rule.onNodeWithText("Αποθήκευση αλλαγών").assertIsNotEnabled()
        rule.onNodeWithText("Η αγορά άλλαξε. Άνοιξε ξανά την κίνηση.").assertExists()
    }
}

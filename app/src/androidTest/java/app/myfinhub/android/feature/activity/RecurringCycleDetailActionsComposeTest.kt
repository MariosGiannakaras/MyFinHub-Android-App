package app.myfinhub.android.feature.activity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.RecurringCyclePaymentDraft
import app.myfinhub.android.core.data.ReviewedRecurringCyclePayment
import app.myfinhub.android.designsystem.MyFinHubTheme
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RecurringCycleDetailActionsComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun reviewedCycleActionsCloseOnRefreshAndDispatchExactRemoval() {
        val today = LocalDate.parse("2026-12-09")
        val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}],
             "recurring":[{"id":"rent","name":"Rent","active":true,"amount":20,
               "category":"Home","accountId":"cash","day":30,"firstExpectedDate":"2026-11-30"}]},
             "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        val fields = RecurringCyclePaymentDraft("rent","2026-12-09","2026-11-30",false,"cash",5.0)
        val recipe = ReviewedRecurringCyclePayment.prepare(base,fields,"payment","2026-12-09T10:00:00Z")
        val initialDoc = recipe.applyCandidate(base)
        val initial = projectCanonicalProduct(initialDoc,today).activityState
        var item by mutableStateOf(initial.items.single())
        val actions = mutableListOf<ActivityAction.ManageRecurringCycle>()
        rule.setContent { MyFinHubTheme {
            ActivityReadDetailScreen(item,initial.accountOptions,mutationBlocked=true,
                onBack={},onEdit={},onDelete={},onDeleted={},
                onManageRecurringCycle={ actions += it },recurringCycleActionsBlocked=false)
        } }
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Διόρθωση πληρωμής"))
        rule.onNodeWithTag("cycle_edit_payment").assertIsEnabled().performClick()
        rule.onNodeWithText("Διόρθωση πληρωμής παγίου").assertExists()
        rule.onNodeWithTag("cycle_posting_date").performScrollTo().assertIsEnabled()
        rule.onNodeWithTag("cycle_due_date").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithText("Επιλογή ημερομηνίας").assertExists()
        rule.onNodeWithText("Επιλογή", substring = false).performClick()
        rule.onNodeWithTag("cycle_payment_amount").performScrollTo().performTextReplacement("0")
        rule.onNodeWithText("Συμπλήρωσε θετικό ποσό.").assertExists()
        rule.onNodeWithText("Αποθήκευση διόρθωσης").assertIsNotEnabled()
        rule.onNodeWithTag("cycle_payment_amount").performTextReplacement("5,00")
        rule.onNodeWithTag("cycle_settled").performScrollTo().assertIsOff()
        rule.onNodeWithText("Οριστική εξόφληση κύκλου").performClick()
        rule.onNodeWithTag("cycle_settled").assertIsOn().performClick().assertIsOff()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        val changed = ReviewedRecurringCyclePayment.correct(initialDoc,recipe.event,
            fields.copy(note="Updated"),"2026-12-09T11:00:00Z").applyCandidate(initialDoc)
        rule.runOnIdle { item=projectCanonicalProduct(changed,today).activityState.items.single() }
        rule.onNodeWithText("Διόρθωση πληρωμής παγίου").assertDoesNotExist()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Διαγραφή πληρωμής"))
        rule.onNodeWithTag("cycle_delete_payment").assertIsEnabled().performClick()
        rule.onNodeWithText("Διαγραφή πληρωμής παγίου;").assertExists()
        rule.onNodeWithText("Διαγραφή",substring=false).performClick()
        rule.runOnIdle {
            assertEquals(1,actions.size)
            assertEquals("payment",actions.single().targetId)
            assertEquals(item.recurringCycleReview,actions.single().expectedReview)
            assertNull(actions.single().correction)
        }
    }
}

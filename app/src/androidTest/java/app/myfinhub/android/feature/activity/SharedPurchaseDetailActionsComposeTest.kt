package app.myfinhub.android.feature.activity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.previewSharedPurchase
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.designsystem.MyFinHubTheme
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SharedPurchaseDetailActionsComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun reviewedGroupControlsConfirmWholeActionAndRevokeStaleDialog() {
        val today = LocalDate.parse("2026-12-07")
        val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"},{"id":"bank","kind":"bank","name":"Bank"}]},
             "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]}]},"events":[]}}
        """.trimIndent()).jsonObject)
        val draft = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-01",5.0,2.5,
            "cash","bank",person="Alex",category="Food",subcategory="Market",note="Lunch")
        val doc = base.previewSharedPurchase(draft,"root","own","2026-12-01T10:00:00Z")
        val initial = projectCanonicalProduct(doc,today).activityState
        var item by mutableStateOf(initial.items.single())
        val actions = mutableListOf<ActivityAction.ManageSharedPurchase>()
        rule.setContent { MyFinHubTheme {
            ActivityReadDetailScreen(item,initial.accountOptions,mutationBlocked = true,
                onBack = {},onEdit = {},onDelete = {},onDeleted = {},
                onManageSharedPurchase = { actions += it },sharedPurchaseActionsBlocked = false,
                sharedPurchaseCategories = initial.expenseCategories)
        } }
        rule.onNodeWithText("Προσωπικό έξοδο · ",substring=true).assertExists()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Συνολικό ποσό"))
        rule.onNodeWithText("Συνολικό ποσό").assertExists()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Food › Market"))
        rule.onNodeWithText("Food › Market").assertExists()
        rule.onNodeWithText("Υποκατηγορία",substring=false).assertDoesNotExist()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Επεξεργασία ομάδας"))
        rule.onNodeWithTag("shared_edit_group").assertIsEnabled().performClick()
        rule.onNodeWithText("Επεξεργασία ολόκληρης ομάδας").assertExists()
        rule.onNodeWithText("Αποθήκευση ομάδας").assertIsEnabled()
        val changed = doc.previewSharedPurchase(draft.copy(note="Other note"),"root","unused",
            "2026-12-02T10:00:00Z",doc.requireSharedPurchaseSnapshot("root"))
        rule.runOnIdle { item = projectCanonicalProduct(changed,today).activityState.items.single() }
        rule.onNodeWithText("Επεξεργασία ολόκληρης ομάδας").assertDoesNotExist()
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Διαγραφή ολόκληρης ομάδας"))
        rule.onNodeWithTag("shared_delete_group").performClick()
        rule.onNodeWithText("Διαγραφή ολόκληρης ομάδας;").assertExists()
        rule.onNodeWithText("Διαγραφή",substring = false).performClick()
        rule.runOnIdle {
            assertEquals(1,actions.size)
            assertEquals("root",actions.single().targetId)
            assertEquals(SharedPurchaseActivityOperation.DeleteGroup,actions.single().operation)
            assertEquals(item.sharedPurchaseReview,actions.single().expectedReview)
        }
    }

    @Test fun groupedSplitEditorRetainsPartsAndDispatchesOneReviewedAction() {
        val today = LocalDate.parse("2026-12-07")
        val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"},{"id":"bank","kind":"bank","name":"Bank"}]},
             "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]}]},"events":[]}}
        """.trimIndent()).jsonObject)
        val parts = Json.parseToJsonElement("""
            [{"id":"coffee","label":"Coffee","category":"Food","subcategory":"Market","amount":1.1,"kind":"expense"},
             {"id":"lunch","label":"Lunch","category":"Food","amount":1.4,"kind":"expense"}]
        """.trimIndent()) as JsonArray
        val draft = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-01",5.0,2.5,
            "cash","bank",person="Alex",note="Lunch",personalParts=parts)
        val doc = base.previewSharedPurchase(draft,"root","own","2026-12-01T10:00:00Z")
        val state = projectCanonicalProduct(doc,today).activityState
        val row = state.items.single()
        val actions = mutableListOf<ActivityAction.ManageSharedPurchase>()
        rule.setContent { MyFinHubTheme {
            ActivityReadDetailScreen(row,state.accountOptions,mutationBlocked = true,
                onBack = {},onEdit = {},onDelete = {},onDeleted = {},
                onManageSharedPurchase = { actions += it },sharedPurchaseActionsBlocked = false,
                sharedPurchaseCategories = state.expenseCategories)
        } }
        rule.onNodeWithTag("activity_detail_list").performScrollToNode(hasText("Επεξεργασία ομάδας"))
        rule.onNodeWithTag("shared_edit_group").assertIsEnabled().performClick()
        rule.onNodeWithText("Κατανομή προσωπικών εξόδων").assertExists()
        rule.onNodeWithText("Αποθήκευση ομάδας").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, actions.size)
            assertEquals(row.sharedPurchaseReview, actions.single().expectedReview)
            val edit = actions.single().operation as SharedPurchaseActivityOperation.Edit
            val allocations = requireNotNull(edit.fields.personalParts)
            assertEquals(listOf("coffee","lunch"), allocations.map { it.id })
            assertEquals(listOf("1.10","1.40"), allocations.map { it.amount })
        }
    }
}

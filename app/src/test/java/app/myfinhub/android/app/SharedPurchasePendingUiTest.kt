package app.myfinhub.android.app

import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.previewSharedPurchase
import app.myfinhub.android.core.data.projectPendingMutationPrefix
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SharedPurchasePendingUiTest {
    @Test fun reviewedDeletionReplayShowsOneLogicalTombstoneAndStaleRecipePreservesServer() {
        val today = LocalDate.parse("2026-12-07")
        val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}]},
            "state":{"settings":{"expenseCategoryTree":[{"name":"Food"}]},"events":[]}}
        """.trimIndent()).jsonObject)
        val server = base.previewSharedPurchase(
            SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-01",5.0,2.5,"cash","bank",category="Food"),
            "root","own","2026-12-01T10:00:00Z")
        val remove = AtomicSharedPurchaseMutation.remove(server,server.requireSharedPurchaseSnapshot("root"),"2026-12-02T10:00:00Z")
        val intent = PendingCanonicalMutationIntent.fromMutation(remove,"delete-group")
        val changed = base.previewSharedPurchase(
            SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-01",5.0,2.5,"cash","bank",category="Food",note="Changed"),
            "root","own","2026-12-02T09:00:00Z")
        val blocked = projectPendingMutationPrefix(changed,listOf(intent))
        assertEquals(0,blocked.appliedCount)
        assertEquals(intent.intentId,blocked.blockedIntentId)
        val original = projectPendingUi(projectCanonicalProduct(blocked.document,today),changed,listOf(intent),today,blocked.appliedCount)
        assertFalse(original.activityState.items.single().pendingSync)
        assertEquals(2.5,original.activityState.visibleExpense,0.001)
        val replay = projectPendingMutationPrefix(server,listOf(intent))
        assertEquals(1,replay.appliedCount)
        assertEquals(remove.applyCandidate(server),replay.document)
        val optimistic = projectPendingUi(projectCanonicalProduct(replay.document,today),server,listOf(intent),today,replay.appliedCount)
        val tombstone = optimistic.activityState.items.single()
        assertEquals("root",tombstone.id)
        assertTrue(tombstone.pendingSync)
        assertEquals("Εκκρεμεί διαγραφή",tombstone.pendingLabel)
        assertEquals(0.0,optimistic.activityState.visibleExpense,0.001)
        assertTrue(optimistic.homeState.recentItems.isEmpty())
    }
}

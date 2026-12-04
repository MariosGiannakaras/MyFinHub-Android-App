package app.myfinhub.android.feature.receipt

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptInboxStoreTest {
    @Test fun persistedLocalReceiptIsOwnerIsolatedAndLinkRequiresFreshExactReview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "receipt-inbox-test-${UUID.randomUUID()}")
        val owner = "owner-A"
        val draft = ReceiptInboxDraft.fromReviewed(ReceiptPrefill("17.43", "2026-12-01", "PRIVATE SYNTHETIC RECEIPT",
            splitLines = listOf(ReceiptPrefillLine("Item A", "7.43"), ReceiptPrefillLine("Item B", "10.00"))))
        val anchor = ReceiptPurchaseAnchor("purchase-id", false, "expense", "2026-12-02", 1743)
        try {
            val store = ReceiptInboxStore(context, directory)
            assertFalse(store.save(owner, draft) { false })
            assertTrue(store.list(owner).isEmpty())
            assertTrue(store.save(owner, draft) { true })
            assertTrue(store.save(owner, draft) { true })
            val reopened = ReceiptInboxStore(context, directory)
            assertEquals(listOf(draft), reopened.list(owner))
            assertTrue(reopened.list("owner-B").isEmpty())
            val ciphertext = directory.listFiles()!!.single().readBytes().toString(Charsets.UTF_8)
            assertFalse(ciphertext.contains("PRIVATE SYNTHETIC RECEIPT"))
            assertFalse(ciphertext.contains("Item A"))
            assertFalse(reopened.associate(owner, draft, anchor) { false })
            assertEquals(listOf(draft), reopened.list(owner))
            assertTrue(reopened.associate(owner, draft, anchor) { true })
            assertFalse(reopened.associate(owner, draft, anchor) { true })
            val linked = reopened.list(owner).single()
            assertEquals(draft.copy(association = anchor), linked)
            assertFalse(reopened.discard(owner, draft) { true })
            assertFalse(reopened.unlink(owner, linked) { false })
            assertTrue(reopened.unlink(owner, linked) { true })
            assertTrue(reopened.discard(owner, draft) { true })
            assertTrue(ReceiptInboxStore(context, directory).list(owner).isEmpty())
        } finally { directory.deleteRecursively() }
    }

    @Test fun unreadableOwnerEnvelopeFailsClosedInsteadOfOverwriting() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "receipt-inbox-corrupt-${UUID.randomUUID()}")
        val store = ReceiptInboxStore(context, directory)
        val draft = ReceiptInboxDraft.fromReviewed(ReceiptPrefill("1.00", "2026-12-01", "TEST"))
        try {
            assertTrue(store.save("test-owner", draft) { true })
            val file = directory.listFiles()!!.single()
            file.writeBytes(ByteArray(40))
            assertTrue(runCatching { store.list("test-owner") }.isFailure)
            assertTrue(runCatching { store.save("test-owner", draft.copy(id = UUID.randomUUID().toString())) { true } }.isFailure)
            assertArrayEquals(ByteArray(40), file.readBytes())
        } finally { directory.deleteRecursively() }
    }
}

package app.myfinhub.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountIbanReviewRevisionTest {
    private val record = AccountMetadataRecord("account-a", null, 5L, "synthetic")

    @Test fun onlyCurrentUniqueEligibleAndAuthorizedMetadataIsReviewable() {
        fun revision(
            accountId: String? = "account-a",
            kind: String? = "bank",
            metadata: AccountMetadataRecord? = record,
            loaded: Boolean = true,
            visible: Boolean = true,
            capability: Boolean = true,
            saving: Boolean = false,
        ) = reviewableAccountIbanRevision(accountId, kind, metadata, loaded, visible, capability, saving)

        assertEquals(5L, revision())
        assertEquals(6L, revision(metadata = record.copy(revision = 6L)))
        assertEquals(0L, revision(metadata = null))
        assertEquals(5L, revision(kind = "savings"))
        assertNull(revision(accountId = null))
        assertNull(revision(accountId = "account-b"))
        assertNull(revision(kind = "cash"))
        assertNull(revision(loaded = false))
        assertNull(revision(visible = false))
        assertNull(revision(capability = false))
        assertNull(revision(saving = true))
    }
}

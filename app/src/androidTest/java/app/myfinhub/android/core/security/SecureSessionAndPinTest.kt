package app.myfinhub.android.core.security

import androidx.test.core.app.ApplicationProvider
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.feature.bankalert.BankSmsInboxStore
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureSessionAndPinTest {
    @Test
    fun sessionRoundTrip_usesKeystoreCipherAndClearsPersistedEnvelope() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val alias = "myfinhub.test.session.${UUID.randomUUID()}"
        val store = DataStoreEncryptedSessionStore(
            context = context,
            cipher = AndroidKeystoreCipher(alias),
        )
        val session = AuthSession(
            accessToken = "synthetic-access-token",
            refreshToken = "synthetic-refresh-token",
            expiresAtEpochSeconds = 99_999,
            userId = "synthetic-owner",
            assuranceLevel = AssuranceLevel.AAL2,
        )

        try {
            store.clear()
            store.save(session)
            assertEquals(session, store.load())
            store.clear()
            assertNull(store.load())
        } finally {
            deleteAlias(alias)
        }
    }

    @Test
    fun credentialChangesReconcileCaptureBeforePersistingOrClearingOwner() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val alias = "myfinhub.test.session.boundary.${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "sms-auth-boundary-${UUID.randomUUID()}")
        val capture = BankSmsInboxStore(context, directory)
        val rawStore = DataStoreEncryptedSessionStore(context, AndroidKeystoreCipher(alias))
        val first = AuthSession("synthetic-access", "synthetic-refresh", 99_999,
            "synthetic-first-${UUID.randomUUID()}", AssuranceLevel.AAL2)
        val next = first.copy(userId = "synthetic-next-${UUID.randomUUID()}")
        val observed = mutableListOf<Pair<String?, String?>>()
        val store = DataStoreEncryptedSessionStore(
            context, AndroidKeystoreCipher(alias),
            onCredentialOwnerChange = { incoming ->
                observed += incoming to rawStore.load()?.userId
                capture.reconcileOwner(incoming)
            },
        )
        try {
            capture.disable()
            rawStore.clear()
            rawStore.save(first)
            assertTrue(capture.enable(first.userId))
            val originalConsent = capture.captureConsent()

            store.save(first.copy(accessToken = "synthetic-refreshed"))
            assertEquals(originalConsent, capture.captureConsent()) // same owner refresh
            store.save(next)
            assertNull(capture.captureConsent())
            assertEquals(next, rawStore.load())
            assertTrue(capture.enable(next.userId))

            store.clear()
            assertNull(capture.captureConsent())
            assertNull(rawStore.load())
            assertEquals(listOf(
                first.userId to first.userId,
                next.userId to first.userId,
                null to next.userId,
            ), observed)
        } finally {
            capture.disable()
            rawStore.clear()
            directory.deleteRecursively()
            deleteAlias(alias)
        }
    }

    @Test
    fun corruptCredentialEnvelopeRevokesCaptureBeforeAutomaticClear() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val alias = "myfinhub.test.session.corrupt.${UUID.randomUUID()}"
        val wrongAlias = "myfinhub.test.session.wrong.${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "sms-auth-corrupt-${UUID.randomUUID()}")
        val capture = BankSmsInboxStore(context, directory)
        val rawStore = DataStoreEncryptedSessionStore(context, AndroidKeystoreCipher(alias))
        val session = AuthSession("synthetic-access", "synthetic-refresh", 99_999,
            "synthetic-corrupt-${UUID.randomUUID()}", AssuranceLevel.AAL2)
        val observed = mutableListOf<Pair<String?, String?>>()
        val brokenStore = DataStoreEncryptedSessionStore(
            context, AndroidKeystoreCipher(wrongAlias),
            onCredentialOwnerChange = { incoming ->
                observed += incoming to rawStore.load()?.userId
                capture.reconcileOwner(incoming)
            },
        )
        try {
            capture.disable()
            rawStore.clear()
            rawStore.save(session)
            assertTrue(capture.enable(session.userId))
            assertNull(brokenStore.load())
            assertNull(capture.captureConsent())
            assertNull(rawStore.load())
            assertEquals(listOf(null to session.userId), observed)
        } finally {
            capture.disable()
            rawStore.clear()
            directory.deleteRecursively()
            deleteAlias(alias)
            deleteAlias(wrongAlias)
        }
    }

    @Test
    fun localPinVerifier_acceptsOnlyEnrolledPinWithoutPersistingPlaintextPin() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val alias = "myfinhub.test.pin.${UUID.randomUUID()}"
        val verifier = AndroidKeystorePinVerifier(context, alias)
        val enrolledPin = charArrayOf('4', '2', '6', '8')
        val wrongPin = charArrayOf('4', '2', '6', '9')

        try {
            verifier.clear()
            assertFalse(verifier.isEnrolled())
            verifier.enroll(enrolledPin)
            assertTrue(verifier.isEnrolled())
            assertTrue(verifier.verify(enrolledPin))
            assertFalse(verifier.verify(wrongPin))
            verifier.clear()
            assertFalse(verifier.isEnrolled())
        } finally {
            enrolledPin.fill('\u0000')
            wrongPin.fill('\u0000')
            deleteAlias(alias)
        }
    }

    private fun deleteAlias(alias: String) {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }
}

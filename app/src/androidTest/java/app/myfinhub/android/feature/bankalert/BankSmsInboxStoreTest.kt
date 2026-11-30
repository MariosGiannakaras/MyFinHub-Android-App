package app.myfinhub.android.feature.bankalert

import android.database.MatrixCursor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.EncryptedPayload
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BankSmsInboxStoreTest {
    private val message = """
        ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ
        ΑΓΟΡΑ 18/10/2026 21:17
        ΚΑΡΤΑ: 1234***9876
        ΠΟΣΟ= 17.43 EUR
        ΑΠΟ: SYNTHETIC SMS STORE
        ΧΩΡΑ: ΕΛΛΑΔΑ
    """.trimIndent()

    @Test fun receiverAdmissionDedupOwnerIsolationAndConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-${UUID.randomUUID()}"
        val other = "other-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory)
        try {
            store.disable()
            assertNull(store.captureConsent())
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            assertFalse(store.receive(consent, "Unknown", 100, message))
            assertFalse(store.receive(consent, "Piraeus", 100, "PIRAEUS OTP 123456"))
            assertTrue(store.receive(consent, "Piraeus", 100, message))
            assertFalse(store.receive(consent, "Piraeus", 100, message))
            assertTrue(store.receive(consent, "Piraeus", 101, message))
            val reopened = BankSmsInboxStore(context, directory)
            val rows = reopened.list(owner)
            assertEquals(2, rows.size)
            assertEquals(2, rows.map { it.eventId }.distinct().size)
            assertEquals(1743L, rows.first().cents)
            assertEquals("9876", rows.first().lastFour)
            assertEquals("", rows.first().alert().accountHint)
            assertTrue(reopened.list(other).isEmpty())
            assertTrue(directory.listFiles().orEmpty().none { it.readBytes().toString(Charsets.UTF_8).contains("SYNTHETIC SMS STORE") })
            reopened.reconcileConfirmed(owner, setOf(rows.first().eventId))
            assertEquals(listOf(rows.last()), reopened.list(owner))
            assertFalse(reopened.receive(consent, "Piraeus", 101, message))
            reopened.reconcileOwner(other)
            assertFalse(reopened.enabled(owner))
            assertFalse(reopened.receive(consent, "Piraeus", 102, message))
            assertTrue(reopened.enable(other))
            assertFalse(reopened.receive(consent, "Piraeus", 102, message))
            assertTrue(reopened.list(other).isEmpty())
            reopened.disable()
            assertTrue(reopened.enable(owner))
            assertFalse(reopened.receive(consent, "Piraeus", 102, message))
            reopened.discard(owner, rows.last().id)
            assertTrue(reopened.list(owner).isEmpty())
        } finally { store.disable(); directory.deleteRecursively() }
    }
    @Test fun recoveryRequiresSeparateConsentAndDeduplicatesLiveAndRepeatedScans() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-recovery-${UUID.randomUUID()}"
        val other = "other-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-recovery-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory)
        fun rows() = MatrixCursor(arrayOf("address", "date_sent", "date", "body")).apply {
            // Deliberately distinct sent/received times, as on a real device.
            addRow(arrayOf<Any>("Piraeus", 100L, 150L, message))
            addRow(arrayOf<Any>("PIRAEUS", 101L, 151L, message))
            addRow(arrayOf<Any>("Other", 102L, 152L, message))
            addRow(arrayOf<Any>("Piraeus", 103L, 9L, message))
            addRow(arrayOf<Any>("Piraeus", 0L, 153L, message))
            addRow(arrayOf<Any>("Piraeus", 104L, 154L, "PIRAEUS OTP 123456"))
        }
        try {
            store.disable()
            assertFalse(store.enableRecovery(owner))
            assertTrue(store.enable(owner))
            val live = requireNotNull(store.captureConsent())
            assertNull(store.recoveryConsent(owner))
            assertTrue(store.receive(live, "Piraeus", 100, message))
            store.recordBroadcast(live, BankSmsAdmission.ADDED)
            assertEquals(BankSmsAdmission.ADDED, store.broadcastStatus(owner)?.outcome)
            assertNull(store.broadcastStatus(other))
            assertTrue(store.enableRecovery(owner))
            val recovery = requireNotNull(store.recoveryConsent(owner))
            assertNotEquals(live, recovery)
            val first = rows().use { scanBankSmsRows(it, owner, store, recovery, 10L, 200L) { true } }
            assertEquals(1, first.added)
            assertEquals(1, first.unsupported)
            assertEquals(1, first.missingSentTime)
            assertFalse(first.failed)
            assertEquals(2, store.list(owner).size)
            val reopened = BankSmsInboxStore(context, directory)
            assertEquals(recovery, reopened.recoveryConsent(owner))
            assertEquals(0, rows().use { scanBankSmsRows(it, owner, reopened, recovery, 10L, 200L) { true } }.added)
            val recovered = reopened.list(owner).first()
            reopened.discard(owner, recovered.id)
            assertEquals(0, rows().use { scanBankSmsRows(it, owner, reopened, recovery, 10L, 200L) { true } }.added)
            assertEquals(1, reopened.list(owner).size)
            reopened.disableRecovery(owner)
            assertTrue(reopened.enabled(owner))
            assertNull(reopened.recoveryConsent(owner))
            assertTrue(reopened.enableRecovery(owner))
            assertEquals(BankSmsAdmission.INACTIVE, reopened.receiveRecovered(owner, recovery, "Piraeus", 105, message))
            val fresh = requireNotNull(reopened.recoveryConsent(owner))
            assertEquals(0, rows().use { scanBankSmsRows(it, owner, reopened, fresh, 10L, 200L) { false } }.added)
            reopened.reconcileOwner(other)
            assertNull(reopened.recoveryConsent(owner))
            assertNull(reopened.broadcastStatus(owner))
            assertEquals(BankSmsAdmission.INACTIVE, reopened.receiveRecovered(owner, fresh, "Piraeus", 106, message))
            assertTrue(reopened.list(other).isEmpty())
        } finally { store.disable(); directory.deleteRecursively() }
    }

    @Test fun recoveryBoundStopsAtScanLimitAndRevocationStopsBeforeNextRow() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-limit-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-limit-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            assertTrue(store.enableRecovery(owner))
            val consent = requireNotNull(store.recoveryConsent(owner))
            val cursor = MatrixCursor(arrayOf("address", "date_sent", "date", "body")).apply {
                repeat(BANK_SMS_MAX_SCAN + 1) { addRow(arrayOf<Any>("Piraeus", 100L, 150L, "OTP")) }
            }
            val result = cursor.use { scanBankSmsRows(it, owner, store, consent, 1, 200) { true } }
            assertTrue(result.limited)
            assertEquals(BANK_SMS_MAX_SCAN, result.unsupported)
            assertTrue(store.list(owner).isEmpty())
            val two = MatrixCursor(arrayOf("address", "date_sent", "date", "body")).apply {
                addRow(arrayOf<Any>("Piraeus", 101L, 150L, message))
                addRow(arrayOf<Any>("Piraeus", 102L, 150L, message))
            }
            var checks = 0
            val revoked = two.use { scanBankSmsRows(it, owner, store, consent, 1, 200) {
                if (++checks == 2) store.disableRecovery(owner)
                true
            } }
            assertEquals(1, revoked.added)
            assertEquals(1, store.list(owner).size)
        } finally { store.disable(); directory.deleteRecursively() }
    }

    @Test fun pendingFingerprintsSurviveReplayHistoryEvictionAndResolution() {
        exerciseHistoryEviction(legacy = false)
    }

    @Test fun upgradingLegacyQueuePreservesKnownPendingReplayHistory() {
        exerciseHistoryEviction(legacy = true)
    }

    @Test fun invalidPendingFingerprintCannotReplaceOrAdmitIntoCorruptQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-corrupt-pin-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-corrupt-pin-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.ADDED, store.admit(consent, "Piraeus", 100, message))
            rewriteSyntheticEnvelope(directory) { envelope ->
                JsonObject(envelope.toMutableMap().apply {
                    // A valid-shaped fingerprint bound to a nonexistent pending ID.
                    put("pendingFingerprints", JsonObject(mapOf(
                        UUID.randomUUID().toString() to JsonPrimitive("a".repeat(64)),
                    )))
                })
            }
            val file = directory.listFiles().orEmpty().single { it.extension == "bin" }
            val corrupt = file.readBytes()
            val reopened = BankSmsInboxStore(context, directory)
            assertTrue(runCatching { reopened.list(owner) }.isFailure)
            assertTrue(runCatching { reopened.enable(owner) }.isFailure)
            assertTrue(runCatching { reopened.admit(consent, "Piraeus", 101, message) }.isFailure)
            assertArrayEquals(corrupt, file.readBytes())
        } finally { store.disable(); directory.deleteRecursively() }
    }

    private fun exerciseHistoryEviction(legacy: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-eviction-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-eviction-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            assertTrue(store.enableRecovery(owner))
            val consent = requireNotNull(store.recoveryConsent(owner))
            assertEquals(BankSmsAdmission.ADDED, store.admit(consent, "Piraeus", 100, message))
            assertEquals(BankSmsAdmission.ADDED, store.receiveRecovered(owner, consent, "Piraeus", 101, message))
            val originals = store.list(owner)
            assertEquals(2, originals.size)

            // Seed 1022 already-resolved synthetic history entries. The next two
            // actual admissions must naturally evict the oldest two seen hashes.
            var originalHashes = emptyList<String>()
            rewriteSyntheticEnvelope(directory) { envelope ->
                originalHashes = envelope.getValue("seen").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(2, originalHashes.size)
                val filler = (1..1022).map { it.toString(16).padStart(64, '0') }
                assertTrue(originalHashes.none { it in filler })
                JsonObject(envelope.toMutableMap().apply {
                    put("seen", JsonArray((originalHashes + filler).map { JsonPrimitive(it) }))
                    if (legacy) {
                        remove("pendingFingerprints")
                        remove("legacyPendingSeen")
                    }
                })
            }
            val reopened = BankSmsInboxStore(context, directory)
            assertEquals(BankSmsAdmission.ADDED, reopened.admit(consent, "Piraeus", 102, message))
            assertEquals(BankSmsAdmission.ADDED, reopened.receiveRecovered(owner, consent, "Piraeus", 103, message))
            rewriteSyntheticEnvelope(directory) { envelope ->
                val history = envelope.getValue("seen").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(1024, history.size)
                assertTrue(originalHashes.none { it in history })
                if (legacy) assertTrue(originalHashes.all { original ->
                    envelope.getValue("legacyPendingSeen").jsonArray.any { it.jsonPrimitive.content == original }
                })
                envelope
            }

            val afterEviction = BankSmsInboxStore(context, directory)
            assertEquals(BankSmsAdmission.DUPLICATE, afterEviction.admit(consent, "Piraeus", 100, message))
            assertEquals(BankSmsAdmission.DUPLICATE, afterEviction.receiveRecovered(owner, consent, "Piraeus", 101, message))
            assertEquals(4, afterEviction.list(owner).size)
            assertEquals(originals, afterEviction.list(owner).takeLast(2))
            afterEviction.discard(owner, originals.first().id)
            afterEviction.reconcileConfirmed(owner, setOf(originals.last().eventId))
            assertEquals(2, afterEviction.list(owner).size)
            // Resolving a pinned row must not make it immediately admissible again.
            assertEquals(BankSmsAdmission.DUPLICATE, afterEviction.admit(consent, "Piraeus", 100, message))
            assertEquals(BankSmsAdmission.DUPLICATE, afterEviction.receiveRecovered(owner, consent, "Piraeus", 101, message))
            if (legacy) {
                assertEquals(BankSmsAdmission.ADDED, afterEviction.admit(consent, "Piraeus", 104, message))
                rewriteSyntheticEnvelope(directory) { envelope ->
                    assertEquals(1023, envelope.getValue("legacyPendingSeen").jsonArray.size)
                    envelope
                }
            }
        } finally { store.disable(); directory.deleteRecursively() }
    }

    /** Test-only encrypted storage fixture; no real inbox or owner data is read. */
    private fun rewriteSyntheticEnvelope(directory: File, transform: (JsonObject) -> JsonObject) {
        val file = directory.listFiles().orEmpty().single { it.extension == "bin" }
        val cipher = AndroidKeystoreCipher("myfinhub_bank_sms_inbox_v1")
        val raw = ByteBuffer.wrap(file.readBytes())
        assertEquals(12, raw.int)
        val iv = ByteArray(12).also { raw.get(it) }
        val encrypted = ByteArray(raw.remaining()).also { raw.get(it) }
        val plaintext = cipher.decrypt(EncryptedPayload(iv, encrypted))
        val decoded = try { Json.parseToJsonElement(plaintext.toString(Charsets.UTF_8)).jsonObject }
            finally { plaintext.fill(0) }
        val updated = transform(decoded).toString().toByteArray(Charsets.UTF_8)
        val payload = try { cipher.encrypt(updated) } finally { updated.fill(0) }
        file.writeBytes(ByteBuffer.allocate(4 + payload.initializationVector.size + payload.ciphertext.size)
            .putInt(payload.initializationVector.size).put(payload.initializationVector).put(payload.ciphertext).array())
    }
}

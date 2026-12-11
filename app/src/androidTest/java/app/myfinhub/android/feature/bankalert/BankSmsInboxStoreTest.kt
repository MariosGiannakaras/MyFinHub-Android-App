package app.myfinhub.android.feature.bankalert

import android.database.MatrixCursor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.EncryptedPayload
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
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


    @Test fun incomingTransferUsesExistingOwnerQueueAndDeduplicationWithoutAccountHint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-transfer-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-transfer-test-${UUID.randomUUID()}")
        val store = BankSmsInboxStore(context, directory, notificationGateway = RecordingBankNotification())
        val transfer = """
            ALERT-ΕΙΣΕΡΧΟΜΕΝΟ ΕΜΒΑΣΜΑ
            14/10/25 09:42
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=18.73 EUR (ΠΙ)
            ΛΟΓ.ΥΠΟΛ=650.25
            ΔΙΑΘ.ΥΠΟΛ=612.40
        """.trimIndent()
        try {
            store.disable()
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.UNSUPPORTED, store.admit(consent, "Other", 100, transfer))
            assertEquals(BankSmsAdmission.ADDED, store.admit(consent, "Piraeus", 100, transfer))
            assertEquals(BankSmsAdmission.DUPLICATE, store.admit(consent, "Piraeus", 100, transfer))
            val row = store.list(owner).single()
            assertEquals(BankAlertParser.Kind.INCOMING_TRANSFER, row.alert().kind)
            assertEquals(1873L, row.cents)
            assertEquals("", row.alert().accountHint)
            assertEquals(BankAlertParser.INCOMING_TRANSFER_DESCRIPTION, row.merchant)
            assertTrue(store.list("different-owner").isEmpty())
            assertTrue(store.enableRecovery(owner))
            val recovery = requireNotNull(store.recoveryConsent(owner))
            assertEquals(BankSmsAdmission.DUPLICATE, store.receiveRecovered(owner, recovery, "Piraeus", 100, transfer))
            store.reconcileConfirmed(owner, setOf(row.eventId))
            assertTrue(store.list(owner).isEmpty())
            assertEquals(BankSmsAdmission.DUPLICATE, store.receiveRecovered(owner, recovery, "Piraeus", 100, transfer))
        } finally { store.disable(); directory.deleteRecursively() }
    }

    @Test fun genericNotificationTracksCurrentConsentAndDurablePendingQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-notice-${UUID.randomUUID()}"
        val other = "other-notice-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-notice-test-${UUID.randomUUID()}")
        val gateway = RecordingBankNotification()
        val store = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        val worker = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            store.publishPendingNotification(consent)
            assertFalse(gateway.visible)
            assertEquals(0, gateway.posts)
            assertEquals(BankSmsAdmission.ADDED, worker.admit(consent, "Piraeus", 100, message))
            worker.publishPendingNotification(consent)
            assertTrue(gateway.visible)
            assertEquals(1, gateway.posts)
            assertEquals(BankSmsAdmission.ADDED, worker.admit(consent, "Piraeus", 101, message))
            val rows = store.list(owner)
            store.discard(owner, rows.first().id)
            assertTrue(gateway.visible) // a different pending row remains
            store.reconcileConfirmed(owner, setOf(rows.last().eventId))
            assertFalse(gateway.visible)
            worker.publishPendingNotification(consent)
            assertEquals(1, gateway.posts) // delayed publication cannot resurrect an empty queue

            assertTrue(store.enableRecovery(owner))
            val recovery = requireNotNull(store.recoveryConsent(owner))
            assertEquals(BankSmsAdmission.ADDED, worker.receiveRecovered(owner, recovery, "Piraeus", 102, message))
            store.disableRecovery(owner)
            worker.publishPendingNotification(recovery)
            assertFalse(gateway.visible) // a delayed recovery cannot post after its own consent is revoked
            val receiveOnly = requireNotNull(store.captureConsent())
            worker.publishPendingNotification(receiveOnly)
            assertTrue(gateway.visible)
            store.disable()
            assertFalse(gateway.visible)
            worker.publishPendingNotification(receiveOnly)
            assertFalse(gateway.visible)
            assertTrue(store.enable(owner))
            val fresh = requireNotNull(store.captureConsent())
            assertNotEquals(receiveOnly, fresh)
            worker.publishPendingNotification(receiveOnly)
            assertFalse(gateway.visible)
            worker.publishPendingNotification(fresh)
            assertTrue(gateway.visible)
            assertTrue(store.enable(other)) // replacement without relying on a separate auth effect
            assertFalse(gateway.visible)
            worker.publishPendingNotification(fresh)
            assertFalse(gateway.visible)
            val otherConsent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.ADDED, worker.admit(otherConsent, "Piraeus", 103, message))
            worker.publishPendingNotification(otherConsent)
            assertTrue(gateway.visible)
            store.discard(owner, store.list(owner).single().id) // inactive owner must not cancel another owner's alert
            assertTrue(gateway.visible)
            store.reconcileOwner(null)
            assertFalse(gateway.visible)
            worker.publishPendingNotification(otherConsent)
            assertFalse(gateway.visible)
        } finally { store.disable(); directory.deleteRecursively() }
    }

    @Test fun notificationPublicationAndConsentRevocationAreOrderedAcrossStoreInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-notice-race-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-notice-race-test-${UUID.randomUUID()}")
        val enteredPost = CountDownLatch(1)
        val finishPost = CountDownLatch(1)
        val gateway = RecordingBankNotification {
            enteredPost.countDown()
            check(finishPost.await(5, TimeUnit.SECONDS))
        }
        val store = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        val worker = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        val executor = Executors.newSingleThreadExecutor()
        var revoker: Thread? = null
        try {
            store.disable()
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.ADDED, worker.admit(consent, "Piraeus", 100, message))
            val publishing = executor.submit { worker.publishPendingNotification(consent) }
            assertTrue(enteredPost.await(5, TimeUnit.SECONDS))
            val revoking = FutureTask<Unit> { store.disable() }
            val revocationThread = Thread(revoking, "bank-sms-test-revocation")
            revoker = revocationThread
            revocationThread.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (revocationThread.state != Thread.State.BLOCKED &&
                !revoking.isDone && System.nanoTime() < deadline) Thread.sleep(5)
            // While the gateway is deliberately suspended, revocation must be
            // blocked at the shared monitor, not allowed to clear ahead of post.
            assertEquals(Thread.State.BLOCKED, revocationThread.state)
            assertFalse(revoking.isDone)
            finishPost.countDown()
            publishing.get(5, TimeUnit.SECONDS)
            revoking.get(5, TimeUnit.SECONDS)
            assertEquals(1, gateway.posts)
            assertFalse(gateway.visible)
            assertNull(store.captureConsent())
            // Conversely, any publication reaching the lock only after revocation is suppressed.
            worker.publishPendingNotification(consent)
            assertEquals(1, gateway.posts)
            assertFalse(gateway.visible)
        } finally {
            finishPost.countDown()
            executor.shutdownNow()
            revoker?.join(5000)
            store.disable()
            directory.deleteRecursively()
        }
    }

    @Test fun oldNotificationIsClearedOnlyForTheCurrentEmptyQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-notice-upgrade-${UUID.randomUUID()}"
        val other = "other-notice-upgrade-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-notice-upgrade-test-${UUID.randomUUID()}")
        val gateway = RecordingBankNotification()
        val store = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            // Simulate an existing system notification from a pre-fix installation.
            gateway.post()
            store.clearNotificationIfEmpty(other)
            assertTrue(gateway.visible)
            store.clearNotificationIfEmpty(owner)
            assertFalse(gateway.visible)
            val consent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.ADDED, store.admit(consent, "Piraeus", 100, message))
            store.publishPendingNotification(consent)
            store.clearNotificationIfEmpty(owner)
            assertTrue(gateway.visible)
        } finally { store.disable(); directory.deleteRecursively() }
    }

    @Test fun notificationServiceFailureDoesNotRollBackDurableAdmissionsOrRevocation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "synthetic-notice-failure-${UUID.randomUUID()}"
        val directory = File(context.noBackupFilesDir, "inbox-notice-failure-test-${UUID.randomUUID()}")
        val gateway = object : BankSmsNotificationGateway {
            override fun post() { error("synthetic notification service failure") }
            override fun clear() { error("synthetic notification service failure") }
        }
        val store = BankSmsInboxStore(context, directory, notificationGateway = gateway)
        try {
            store.disable()
            assertTrue(store.enable(owner))
            val consent = requireNotNull(store.captureConsent())
            assertEquals(BankSmsAdmission.ADDED, store.admit(consent, "Piraeus", 100, message))
            store.publishPendingNotification(consent)
            val row = store.list(owner).single()
            store.discard(owner, row.id)
            assertTrue(store.list(owner).isEmpty())
            store.disable()
            assertNull(store.captureConsent())
        } finally { store.disable(); directory.deleteRecursively() }
    }

    private class RecordingBankNotification(
        private val beforePost: () -> Unit = {},
    ) : BankSmsNotificationGateway {
        @Volatile var visible = false
            private set
        @Volatile var posts = 0
            private set

        override fun post() {
            beforePost()
            posts++
            visible = true
        }

        override fun clear() { visible = false }
    }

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
            val permissionLost = rows().use { scanBankSmsRows(it, owner, reopened, fresh, 10L, 200L) { false } }
            assertEquals(0, permissionLost.added)
            assertTrue(permissionLost.accessLost)
            assertFalse(permissionLost.failed)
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
            assertTrue(revoked.accessLost)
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

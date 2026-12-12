package app.myfinhub.android.core.data

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.EncryptedPayload
import app.myfinhub.android.core.security.SecureValueCipher
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedFinanceLocalStoreTest {
    private lateinit var context: Context
    private lateinit var store: EncryptedFinanceLocalStore

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        store = EncryptedFinanceLocalStore(context)
        store.clear()
    }

    @After
    fun tearDown() = runBlocking {
        store.clear()
    }

    @Test
    fun encryptedSnapshotAndMixedPendingMutations_surviveStoreRecreationWithoutPlaintext() = runBlocking {
        val secretMarker = "OFFLINE-FINANCE-PLAINTEXT-MUST-NOT-APPEAR"
        val document = document(secretMarker)
        val append = PendingCanonicalMutationIntent.fromMutation(
            mutation = AppendCanonicalEvent(event("evt-offline-1", "Καφές"), NOW),
            intentId = "intent-append",
        )
        val edit = PendingCanonicalMutationIntent.fromMutation(
            mutation = EditCanonicalActivity("evt-existing", "Offline edit", "Food", NOW),
            intentId = "intent-edit",
        )
        val budget = PendingCanonicalMutationIntent.fromMutation(
            mutation = UpsertOverallBudget("2026-09", 420.0, 75, "budget-offline", NOW),
            intentId = "intent-budget",
        )
        val card = PendingCanonicalMutationIntent.fromMutation(
            mutation = DeactivateCanonicalCard("card-1", NOW),
            intentId = "intent-card",
            syncState = PendingMutationSyncState.NEEDS_REVIEW,
        )

        store.save(
            FinanceLocalSnapshot(
                userId = "owner-user",
                serverDocument = document,
                pendingMutations = listOf(append, edit, budget, card),
                lastSuccessfulSync = "2026-09-03T19:59:00Z",
            ),
        )

        val recreated = EncryptedFinanceLocalStore(context)
        val loaded = recreated.load("owner-user")
        requireNotNull(loaded)

        assertEquals(document.raw, loaded.serverDocument.raw)
        assertEquals(
            listOf("intent-append", "intent-edit", "intent-budget", "intent-card"),
            loaded.pendingMutations.map(PendingCanonicalMutationIntent::intentId),
        )
        assertEquals(PendingMutationKind.APPEND_EVENT, loaded.pendingMutations[0].kind)
        assertEquals(PendingMutationKind.EDIT_ACTIVITY, loaded.pendingMutations[1].kind)
        assertEquals(PendingMutationKind.UPSERT_OVERALL_BUDGET, loaded.pendingMutations[2].kind)
        assertEquals(PendingMutationKind.DEACTIVATE_CARD, loaded.pendingMutations[3].kind)
        assertEquals(PendingMutationSyncState.NEEDS_REVIEW, loaded.pendingMutations[3].syncState)
        assertEquals("2026-09-03T19:59:00Z", loaded.lastSuccessfulSync)

        val optimistic = loaded.pendingMutations.fold(loaded.serverDocument) { current, pending ->
            pending.asMutation().apply(current)
        }
        assertTrue(optimistic.state.array("events").any { (it as? JsonObject)?.string("id") == "evt-offline-1" })
        assertEquals("Offline edit", optimistic.state.array("events").mapNotNull { it as? JsonObject }.first { it.string("id") == "evt-existing" }.string("note"))
        assertEquals(false, optimistic.state.array("cards").mapNotNull { it as? JsonObject }.first { it.string("id") == "card-1" }.bool("active"))

        val dataStoreFile = File(context.filesDir, "datastore/finance_offline_v1.preferences_pb")
        assertTrue(dataStoreFile.exists())
        assertFalse(dataStoreFile.readBytes().decodeToString().contains(secretMarker))
        assertFalse(dataStoreFile.readBytes().decodeToString().contains("Offline edit"))
    }

    @Test
    fun freshServerConflictPreservesWholeEncryptedQueueAndOriginalDeliveryStates() = runBlocking {
        val baseline = document("RETAIN-CONFLICT")
        val first = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-prefix", "Prefix"), NOW), "prefix")
        val conflicting = PendingCanonicalMutationIntent.fromMutation(
            AppendCanonicalEvent(event("evt-collision", "Local amount"), NOW), "conflict",
            PendingMutationSyncState.NEEDS_REVIEW)
        val tail = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("evt-existing", NOW), "tail")
        val queue = listOf(first, conflicting, tail)
        val previous = FinanceLocalSnapshot("owner-user", baseline, queue, NOW)
        store.save(previous)
        val latest = baseline.copy(raw = baseline.raw.updated("state", baseline.state.updated("events",
            JsonArray(baseline.state.array("events") + event("evt-collision", "Different server event")))))
        // Reconnecting may reveal a conflict after the old snapshot had been valid.
        store.save(previous.copy(serverDocument = latest))
        val reopened = requireNotNull(EncryptedFinanceLocalStore(context).load(previous.userId))
        assertEquals(latest.raw, reopened.serverDocument.raw)
        assertEquals(queue, reopened.pendingMutations)
        val projection = projectPendingMutationPrefix(reopened.serverDocument, reopened.pendingMutations)
        assertEquals(1, projection.appliedCount)
        assertEquals("conflict", projection.blockedIntentId)
        assertEquals(first.asMutation().apply(latest).raw, projection.document.raw)
        assertTrue(reconcileSatisfiedPendingMutations(latest, queue) == queue)
        assertTrue(runCatching { applyValidatedPendingMutations(latest, queue) }.isFailure)
        assertFalse(context.financeOfflineDataStore.data.first()[booleanPreferencesKey(
            "finance_recovery_hold_owner_${financeCacheOwnerSlotHash(previous.userId)}")] == true)
    }

    @Test
    fun enabledLoanRecipeSurvivesEncryptedReplayAndConflictingLoanEvidence() = runBlocking {
        val baseline = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"}],"loans":[{"id":"loan","name":"Δάνειο",
              "accountingMode":"liability-repayment","total":100,"installment":25,"installments":4,
              "principalBaseline":{"date":"2026-09-01","principal":80}}]},"state":{"settings":{},"events":[]}}
        """.trimIndent()).jsonObject)
        val recipe = AtomicLoanLiabilityMutation.replace(baseline, ExplicitLoanPaymentDraft("payment", "loan",
            "2026-09-03", "cash", 25.37, 20.10, 4.27, 1.0, 1, "Δάνεια"), NOW)
        val intent = PendingCanonicalMutationIntent.fromMutation(recipe, "loan", PendingMutationSyncState.NEEDS_REVIEW)
        val tail = PendingCanonicalMutationIntent.fromMutation(AppendCanonicalEvent(event("evt-tail", "Tail"), NOW), "tail")
        val snapshot = FinanceLocalSnapshot("owner-user", baseline, listOf(intent, tail), NOW)
        store.save(snapshot)
        val reopened = requireNotNull(EncryptedFinanceLocalStore(context).load(snapshot.userId))
        assertEquals(snapshot, reopened)
        val restored = reopened.pendingMutations.first().asMutation() as AtomicLoanLiabilityMutation
        val saved = restored.apply(baseline)
        assertEquals(recipe.applyCandidate(baseline),saved)
        assertTrue(intent.isSatisfiedBy(saved))
        assertFalse(intent.isSatisfiedBy(baseline))
        val replay = projectPendingMutationPrefix(reopened.serverDocument,listOf(intent))
        assertEquals(1,replay.appliedCount)
        assertEquals(saved,replay.document)
        assertNull(replay.blockedIntentId)
        val conflictingServer = AtomicLoanLiabilityMutation.replace(baseline,
            ExplicitLoanPaymentDraft("other-payment","loan","2026-09-03","cash",1.0,0.0,1.0,0.0,0,"Δάνεια"),NOW)
            .apply(baseline)
        val conflicting = snapshot.copy(serverDocument=conflictingServer)
        store.save(conflicting)
        val conflicted = requireNotNull(EncryptedFinanceLocalStore(context).load(snapshot.userId))
        assertEquals(conflicting,conflicted)
        val blocked = projectPendingMutationPrefix(conflicted.serverDocument,conflicted.pendingMutations)
        assertEquals("loan",blocked.blockedIntentId)
        assertEquals(0,blocked.appliedCount)
        assertEquals(conflictingServer,blocked.document)
        assertFalse(intent.isSatisfiedBy(conflictingServer))
        assertTrue(nextPendingReplayBatch(reopened.pendingMutations, false).isEmpty())
        assertEquals(listOf(intent), nextPendingReplayBatch(reopened.pendingMutations, true))
        assertEquals(listOf(intent), undoLatestNeverSentPendingMutation(reopened.pendingMutations))
        val bad = intent.copy(payload = intent.payload.updated("after", JsonPrimitive(false)))
        assertTrue(runCatching { store.save(conflicting.copy(pendingMutations = listOf(intent, bad.copy(intentId = "bad")))) }.isFailure)
        assertEquals(conflicting, EncryptedFinanceLocalStore(context).load(snapshot.userId))
    }

    @Test
    fun conflictingGroupRecipeRemainsDurableButMalformedSuffixCannotOverwriteIt() = runBlocking {
        val baseline = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}]},
             "state":{"settings":{"expenseCategoryTree":[{"name":"Food"}]},"events":[]}}
        """.trimIndent()).jsonObject)
        // Synthetic recipe on the enabled writer, never a live production save.
        val recipe = AtomicSharedPurchaseMutation.replace(baseline,
            SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE, "2026-09-03", 5.0, 2.5, "cash", "bank", category = "Food"),
            "root", "own", NOW)
        val group = PendingCanonicalMutationIntent.fromMutation(recipe, "group", PendingMutationSyncState.NEEDS_REVIEW)
        val tail = PendingCanonicalMutationIntent.fromMutation(AppendCanonicalEvent(event("evt-tail", "Tail"), NOW), "tail")
        val healthy = FinanceLocalSnapshot("owner-user", baseline, listOf(group, tail), NOW)
        store.save(healthy)
        assertEquals(healthy, EncryptedFinanceLocalStore(context).load(healthy.userId))
        val replay = projectPendingMutationPrefix(baseline, listOf(group))
        assertEquals(1, replay.appliedCount)
        assertTrue(group.isSatisfiedBy(replay.document))
        val conflictingServer = baseline.previewSharedPurchase(
            SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE, "2026-09-03", 5.0, 2.5, "cash", "bank", category = "Food", note = "Other"),
            "root", "own", NOW)
        val snapshot = healthy.copy(serverDocument = conflictingServer)
        store.save(snapshot)
        val recreated = requireNotNull(EncryptedFinanceLocalStore(context).load(snapshot.userId))
        assertEquals(snapshot, recreated)
        val projection = projectPendingMutationPrefix(conflictingServer, recreated.pendingMutations)
        assertEquals(0, projection.appliedCount)
        assertEquals("group", projection.blockedIntentId)
        assertEquals(conflictingServer.raw, projection.document.raw)
        assertFalse(group.isSatisfiedBy(conflictingServer))
        assertTrue(nextPendingReplayBatch(recreated.pendingMutations, false).isEmpty())
        val undone = undoLatestNeverSentPendingMutation(recreated.pendingMutations)
        assertEquals(listOf(group), undone)
        assertEquals(undone, undoLatestNeverSentPendingMutation(undone))
        // Decode every payload, including successors that cannot yet be applied.
        val malformed = group.copy(intentId = "malformed", payload = group.payload.updated("after", JsonPrimitive(false)))
        assertTrue(runCatching { store.save(snapshot.copy(pendingMutations = listOf(group, malformed))) }.isFailure)
        assertEquals(snapshot, EncryptedFinanceLocalStore(context).load(snapshot.userId))
        val file = File(context.filesDir, "datastore/finance_offline_v1.preferences_pb")
        assertFalse(file.readBytes().decodeToString().contains("sharedPurchaseGroupId"))
    }

    @Test
    fun failedDecryptKeepsCiphertextAndPreventsSilentOverwriteEvenAfterRecreation() = runBlocking {
        val original = FinanceLocalSnapshot(
            userId = "owner-user", serverDocument = document("PENDING-DO-NOT-LOSE"),
            pendingMutations = listOf(PendingCanonicalMutationIntent.fromMutation(
                mutation = AppendCanonicalEvent(event("evt-pending", "Εκκρεμής κίνηση"), NOW),
                intentId = "intent-do-not-lose",
            )), lastSuccessfulSync = NOW,
        )
        store.save(original)
        val originalPreferences = context.financeOfflineDataStore.data.first()
        val slotHash = financeCacheOwnerSlotHash("owner-user")
        val ivKey = stringPreferencesKey("finance_iv_owner_$slotHash")
        val ciphertextKey = stringPreferencesKey("finance_ciphertext_owner_$slotHash")
        val originalIv = requireNotNull(originalPreferences[ivKey])
        val originalCiphertext = requireNotNull(originalPreferences[ciphertextKey])
        val brokenCipher = object : SecureValueCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedPayload =
                throw UnsupportedOperationException("Test must never encrypt with bad cipher")
            override fun decrypt(payload: EncryptedPayload): ByteArray =
                throw IllegalStateException("Injected decrypt failure")
        }
        val failingStore = EncryptedFinanceLocalStore(context, cipher = brokenCipher)
        assertTrue(runCatching { failingStore.load("owner-user") }
            .exceptionOrNull() is FinanceLocalRestoreException)
        val afterFailure = context.financeOfflineDataStore.data.first()
        assertEquals(originalIv, afterFailure[ivKey])
        assertEquals(originalCiphertext, afterFailure[ciphertextKey])
        assertEquals(true, afterFailure[booleanPreferencesKey("finance_recovery_hold_owner_$slotHash")])
        // The safety hold is durable across store recreation and owner actions.
        assertTrue(runCatching { EncryptedFinanceLocalStore(context).load("owner-user") }
            .exceptionOrNull() is FinanceLocalRestoreException)
        assertTrue(runCatching { store.save(original.copy(pendingMutations = emptyList())) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        val afterRejectedSave = context.financeOfflineDataStore.data.first()
        assertEquals(originalIv, afterRejectedSave[ivKey])
        assertEquals(originalCiphertext, afterRejectedSave[ciphertextKey])
    }

    @Test
    fun datastoreReadIoFailureDoesNotMasqueradeAsMissingOfflineQueue() = runBlocking {
        val original = ownerSnapshot("owner-user", "RETAIN-IO-FAIL", "evt-io-fail")
        store.save(original)
        val unsafeRead = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                throw IOException("Synthetic corrupt preference bytes; keep private")
            }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IOException("Synthetic store write failure")
        }
        val failing = EncryptedFinanceLocalStore(context, preferencesStore = unsafeRead)
        assertTrue(runCatching { failing.load(original.userId) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        // Neither a reset nor an overwrite of the real encrypted cache was attempted.
        val reopened = requireNotNull(EncryptedFinanceLocalStore(context).load(original.userId))
        assertEquals(original.serverDocument.raw, reopened.serverDocument.raw)
        assertEquals(original.pendingMutations, reopened.pendingMutations)
    }

    @Test
    fun failureToPersistRecoveryHoldStillFailsClosedAndPreservesCiphertext() = runBlocking {
        val original = ownerSnapshot("owner-user", "RETAIN-HOLD-FAIL", "evt-hold-fail")
        store.save(original)
        val realStore = context.financeOfflineDataStore.data.first()
        val hash = financeCacheOwnerSlotHash(original.userId)
        val ivKey = stringPreferencesKey("finance_iv_owner_$hash")
        val ciphertextKey = stringPreferencesKey("finance_ciphertext_owner_$hash")
        val originalIv = requireNotNull(realStore[ivKey])
        val originalCiphertext = requireNotNull(realStore[ciphertextKey])
        val incomplete = emptyPreferences().toMutablePreferences().apply {
            this[ivKey] = originalIv
            // Missing ciphertext triggers an attempted durable recovery hold.
        }
        var attemptedHold = false
        val readButUnwritable = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flowOf(incomplete)
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                attemptedHold = true
                throw IOException("Cannot write recovery hold")
            }
        }
        val failing = EncryptedFinanceLocalStore(context, preferencesStore = readButUnwritable)
        assertTrue(runCatching { failing.load(original.userId) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        assertTrue(attemptedHold)
        val preserved = context.financeOfflineDataStore.data.first()
        assertEquals(originalIv, preserved[ivKey])
        assertEquals(originalCiphertext, preserved[ciphertextKey])
        assertEquals(original.pendingMutations, store.load(original.userId)?.pendingMutations)
    }

    @Test
    fun cancelledDatastoreReadIsNotSwallowedAsARecoveryFailure() = runBlocking {
        val cancelled = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw CancellationException("Synthetic cancellation") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw CancellationException("Synthetic cancellation")
        }
        assertTrue(runCatching {
            EncryptedFinanceLocalStore(context, preferencesStore = cancelled).load("owner-user")
        }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun differentUsersCanSwitchWithoutOverwritingEachOthersUnsentFinancialWork() = runBlocking {
        val alice = ownerSnapshot("owner-alice", "ALICE-PRIVATE", "evt-alice")
        val bob = ownerSnapshot("owner-bob", "BOB-PRIVATE", "evt-bob")
        store.save(alice)
        assertNull(EncryptedFinanceLocalStore(context).load("owner-bob"))
        store.save(bob)
        val restoredAlice = EncryptedFinanceLocalStore(context).load("owner-alice")
        val restoredBob = EncryptedFinanceLocalStore(context).load("owner-bob")
        assertEquals(alice.serverDocument.raw, restoredAlice?.serverDocument?.raw)
        assertEquals(alice.pendingMutations, restoredAlice?.pendingMutations)
        assertEquals(bob.serverDocument.raw, restoredBob?.serverDocument?.raw)
        assertEquals(bob.pendingMutations, restoredBob?.pendingMutations)
        assertNull(EncryptedFinanceLocalStore(context).load("never-logged-in"))
    }

    @Test
    fun installedLegacySingleSlotSurvivesAnotherOwnersFirstLoginAndSave() = runBlocking {
        val legacyOwner = "legacy-owner"
        val legacyId = "evt-legacy"
        val legacyIv = stringPreferencesKey("finance_iv")
        val legacyCiphertext = stringPreferencesKey("finance_ciphertext")
        // Generate a genuine installed v1-format payload (legacy
        // pendingTransactions rather than generic pendingMutations) using
        // this installation's same non-exportable Android Keystore alias.
        val legacyJson = JsonObject(mapOf(
            "userId" to JsonPrimitive(legacyOwner),
            "serverDocument" to document("LEGACY-PRIVATE").raw,
            "pendingTransactions" to JsonArray(listOf(JsonObject(mapOf(
                "event" to event(legacyId, "Ιστορική offline κίνηση"),
                "nowIso" to JsonPrimitive(NOW),
                "syncState" to JsonPrimitive("NEVER_SENT"),
            )))),
            "lastSuccessfulSync" to JsonPrimitive(NOW),
        ))
        val payload = AndroidKeystoreCipher("myfinhub.finance-offline.aes.v1")
            .encrypt(legacyJson.toString().encodeToByteArray())
        context.financeOfflineDataStore.edit { prefs ->
            prefs[legacyIv] = Base64.encodeToString(payload.initializationVector, Base64.NO_WRAP)
            prefs[legacyCiphertext] = Base64.encodeToString(payload.ciphertext, Base64.NO_WRAP)
        }
        val prior = context.financeOfflineDataStore.data.first()
        val originalIv = requireNotNull(prior[legacyIv])
        val originalCiphertext = requireNotNull(prior[legacyCiphertext])
        assertNull(store.load("other-owner"))
        store.save(ownerSnapshot("other-owner", "OTHER-PRIVATE", "evt-other"))
        val after = context.financeOfflineDataStore.data.first()
        assertEquals(originalIv, after[legacyIv])
        assertEquals(originalCiphertext, after[legacyCiphertext])
        val restoredLegacy = requireNotNull(EncryptedFinanceLocalStore(context).load(legacyOwner))
        assertEquals(listOf("legacy-append-$legacyId"),
            restoredLegacy.pendingMutations.map(PendingCanonicalMutationIntent::intentId))
        assertEquals(PendingMutationKind.APPEND_EVENT, restoredLegacy.pendingMutations.single().kind)
        assertEquals(PendingMutationSyncState.NEVER_SENT, restoredLegacy.pendingMutations.single().syncState)
        assertEquals("other-owner", EncryptedFinanceLocalStore(context).load("other-owner")?.userId)

        // The original owner can migrate the validated legacy queue into
        // a new owner-specific slot without clearing either owner or v1.
        store.save(restoredLegacy.copy(lastSuccessfulSync = "2026-09-04T00:00:00Z"))
        val reopened = requireNotNull(EncryptedFinanceLocalStore(context).load(legacyOwner))
        assertEquals(restoredLegacy.pendingMutations, reopened.pendingMutations)
        assertEquals("2026-09-04T00:00:00Z", reopened.lastSuccessfulSync)
        assertEquals(originalCiphertext, context.financeOfflineDataStore.data.first()[legacyCiphertext])
    }

    @Test
    fun corruptedOwnerSlotDoesNotDeleteOtherOwnersIndependentSnapshot() = runBlocking {
        val alice = ownerSnapshot("owner-alice", "ALICE", "evt-alice")
        val bob = ownerSnapshot("owner-bob", "BOB", "evt-bob")
        store.save(alice)
        store.save(bob)
        val failingStore = EncryptedFinanceLocalStore(context, cipher = object : SecureValueCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedPayload =
                throw UnsupportedOperationException("Unexpected encrypt")
            override fun decrypt(payload: EncryptedPayload): ByteArray =
                throw IllegalStateException("Injected decrypt failure")
        })
        assertTrue(runCatching { failingStore.load(alice.userId) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        assertEquals(bob.pendingMutations, store.load(bob.userId)?.pendingMutations)
        assertTrue(runCatching { store.save(alice) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        store.save(bob.copy(lastSuccessfulSync = "2026-09-05T00:00:00Z"))
        assertEquals("2026-09-05T00:00:00Z",
            EncryptedFinanceLocalStore(context).load(bob.userId)?.lastSuccessfulSync)
    }

    @Test
    fun snapshot_isScopedToAuthenticatedUser() = runBlocking {
        val document = CanonicalFinanceDocument(
            JsonObject(
                mapOf(
                    "schemaVersion" to JsonPrimitive(3),
                    "seed" to JsonObject(emptyMap()),
                    "state" to JsonObject(emptyMap()),
                ),
            ),
        )
        store.save(
            FinanceLocalSnapshot(
                userId = "owner-user",
                serverDocument = document,
                pendingMutations = emptyList(),
                lastSuccessfulSync = null,
            ),
        )

        assertNull(EncryptedFinanceLocalStore(context).load("different-user"))
        assertEquals("owner-user", EncryptedFinanceLocalStore(context).load("owner-user")?.userId)
    }

    @Test
    fun preparedCiphertextDoesNotReplaceOwnerSnapshotUntilExplicitDurableCommit() = runBlocking {
        val old = ownerSnapshot("prepared-owner", "OLD", "evt-old")
        val next = ownerSnapshot("prepared-owner", "NEW", "evt-new")
        val other = ownerSnapshot("other-owner", "OTHER", "evt-other")
        store.save(old)
        store.save(other)

        val prepared = store.prepareSave(next)
        assertEquals(old, store.load(old.userId))
        assertEquals(other, store.load(other.userId))
        store.savePrepared(prepared)
        assertEquals(next, EncryptedFinanceLocalStore(context).load(next.userId))
        assertEquals(other, store.load(other.userId))

        // A recovery hold set AFTER encryption must still reject the commit.
        val blocked = store.prepareSave(old)
        val holdKey = booleanPreferencesKey("finance_recovery_hold_owner_${financeCacheOwnerSlotHash(old.userId)}")
        context.financeOfflineDataStore.edit { it[holdKey] = true }
        val before = context.financeOfflineDataStore.data.first()
        assertTrue(runCatching { store.savePrepared(blocked) }
            .exceptionOrNull() is FinanceLocalRestoreException)
        assertEquals(before, context.financeOfflineDataStore.data.first())
    }

    @Test
    fun cancelledBackgroundEncryptionCannotCommitOrReplaceExistingQueue() = runBlocking {
        val old = ownerSnapshot("cancel-owner", "OLD", "evt-old")
        val next = ownerSnapshot("cancel-owner", "NEW", "evt-new")
        store.save(old)
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val realCipher = AndroidKeystoreCipher("myfinhub.finance-offline.aes.v1")
        val blockingStore = EncryptedFinanceLocalStore(context, cipher = object : SecureValueCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedPayload {
                entered.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
                return realCipher.encrypt(plaintext)
            }
            override fun decrypt(payload: EncryptedPayload): ByteArray = realCipher.decrypt(payload)
        })
        val write = launch {
            val prepared = blockingStore.prepareSave(next)
            blockingStore.savePrepared(prepared)
        }
        try {
            withTimeout(10_000) { entered.await() }
            write.cancel()
        } finally {
            release.countDown()
            write.cancelAndJoin()
        }
        assertEquals(old, EncryptedFinanceLocalStore(context).load(old.userId))
    }

    private fun ownerSnapshot(owner: String, marker: String, eventId: String) =
        FinanceLocalSnapshot(
            userId = owner, serverDocument = document(marker),
            pendingMutations = listOf(PendingCanonicalMutationIntent.fromMutation(
                mutation = AppendCanonicalEvent(event(eventId, "Εκκρεμής εργασία"), NOW),
                intentId = "pending-$eventId",
            )),
            lastSuccessfulSync = NOW,
        )

    private fun document(marker: String): CanonicalFinanceDocument = CanonicalFinanceDocument(
        Json.parseToJsonElement(
            """
            {
              "schemaVersion":3,
              "updatedAt":"$NOW",
              "seed":{"accounts":[],"transactions":[]},
              "state":{
                "events":[{"id":"evt-existing","date":"2026-09-03","kind":"expense","amount":9.0,"note":"Original","category":"Old"}],
                "cards":[{"id":"card-1","active":true,"nickname":"Test"}],
                "privateMarker":"$marker"
              }
            }
            """.trimIndent(),
        ).jsonObject,
    )

    private fun event(id: String, note: String): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "date" to JsonPrimitive("2026-09-03"),
            "kind" to JsonPrimitive("expense"),
            "amount" to JsonPrimitive(5.0),
            "note" to JsonPrimitive(note),
        ),
    )

    private companion object {
        const val NOW = "2026-09-03T20:00:00Z"
    }
}

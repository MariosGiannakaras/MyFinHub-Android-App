package app.myfinhub.android.core.data

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.network.ApiFailureKind
import app.myfinhub.android.core.network.ApiResult
import app.myfinhub.android.core.network.MyFinHubApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceRepositoryTest {
    private val session = AuthSession("token", "refresh", 999_999, "owner", AssuranceLevel.AAL2)
    private val document = CanonicalFinanceDocument(
        Json.parseToJsonElement(
            """{"updatedAt":"2026-08-22T00:00:00Z","seed":{},"state":{"events":[]}}""",
        ).jsonObject,
    )

    @Test
    fun suspendedReadBudgetExpiresAndCanBeRetriedWithoutWriting() = runBlocking {
        val never = CompletableDeferred<ApiResult<CanonicalFinanceEnvelope>>()
        var shouldSuspend = true
        val api = FakeFinanceApi(
            load = { if (shouldSuspend) never.await() else ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { error("A read retry must never write") },
        )
        val repository = FinanceRepository(api, FinanceRetryPolicy(maxReadDurationMillis = 100))
        repository.load(session)
        val failure = repository.state.value as FinanceSyncState.Error
        assertEquals(ApiFailureKind.NETWORK, failure.failure.kind)
        assertTrue(failure.failure.retryable)
        assertEquals(1, api.loadCalls)
        assertEquals(0, api.saveCalls)
        shouldSuspend = false
        repository.load(session)
        assertTrue(repository.state.value is FinanceSyncState.Ready)
        assertEquals(2, api.loadCalls)
        assertEquals(0, api.saveCalls)
    }

    @Test
    fun revisionConflict_preservesEditedDocumentInsteadOfOverwriting() = runBlocking {
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Failure(ApiFailureKind.REVISION_CONFLICT) },
        )
        val repository = repository(api)
        repository.load(session)

        repository.save(session, document)

        val state = repository.state.value as FinanceSyncState.Conflict
        assertEquals("7", state.expectedRevision)
        assertEquals(document, state.localDocument)
    }


    @Test
    fun pendingCardSecretCleanup409_isAnErrorAndNeverARevisionRetry() = runBlocking {
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Failure(ApiFailureKind.CARD_CLEANUP_REQUIRED,
                statusCode = 409, serverCode = "CARD_CLEANUP_INTENT_REQUIRED") },
        )
        val repository = repository(api)
        repository.load(session)

        repository.save(session, document)

        val state = repository.state.value as FinanceSyncState.Error
        assertEquals(ApiFailureKind.CARD_CLEANUP_REQUIRED, state.failure.kind)
        assertEquals(409, state.failure.statusCode)
        assertEquals(1, api.saveCalls)
        assertEquals("7", state.recoverableEnvelope?.revision)
    }

    @Test
    fun successfulWrite_advancesRevisionWithoutCreatingLocalDatabase() = runBlocking {
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8", "saved-again")) },
        )
        val repository = repository(api)
        repository.load(session)

        val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
        val receipt = repository.save(session, document, expectedBaseline = baseline)

        val state = repository.state.value as FinanceSyncState.Ready
        assertEquals(state, receipt)
        assertEquals("8", state.envelope.revision)
        repository.clear()
        assertTrue(repository.state.value is FinanceSyncState.Empty)
    }

    @Test
    fun unexpectedApiException_isContainedAsRetryableServerFailure() = runBlocking {
        val api = FakeFinanceApi(
            load = { error("synthetic transport bug") },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)

        repository.load(session)

        val state = repository.state.value as FinanceSyncState.Error
        assertEquals(ApiFailureKind.SERVER, state.failure.kind)
        assertTrue(state.failure.retryable)
        assertEquals(2, api.loadCalls)
    }

    @Test
    fun transientReadFailure_retriesOnceAndRecovers() = runBlocking {
        var first = true
        val api = FakeFinanceApi(
            load = {
                if (first) {
                    first = false
                    ApiResult.Failure(ApiFailureKind.NETWORK, retryable = true)
                } else {
                    ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved"))
                }
            },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)

        repository.load(session)

        assertTrue(repository.state.value is FinanceSyncState.Ready)
        assertEquals(2, api.loadCalls)
    }

    @Test
    fun deviceSessionTouchFailure_retriesOneFinanceGetButNeverLoopsOrRetriesInvalidFinance() = runBlocking {
        val serverRace = ApiResult.Failure(
            kind = ApiFailureKind.SERVER,
            retryable = true,
            statusCode = 400,
            serverCode = "DEVICE_REGISTRY_UNAVAILABLE",
        )
        val api = FakeFinanceApi(
            load = { serverRace },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val firstRepository = repository(api)
        firstRepository.load(session)
        val failure = (firstRepository.state.value as FinanceSyncState.Error).failure
        assertEquals(ApiFailureKind.SERVER, failure.kind)
        assertEquals("DEVICE_REGISTRY_UNAVAILABLE", failure.serverCode)
        assertEquals(2, api.loadCalls)

        val invalidApi = FakeFinanceApi(
            load = { ApiResult.Failure(ApiFailureKind.INVALID_DATA, statusCode = 400) },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val invalidRepo = repository(invalidApi)
        invalidRepo.load(session)
        assertEquals(ApiFailureKind.INVALID_DATA,
            (invalidRepo.state.value as FinanceSyncState.Error).failure.kind)
        assertEquals(1, invalidApi.loadCalls)
    }

    @Test
    fun deviceSessionTouchFailure_thenSuccessfulReadRecoversWithoutAnyFinanceWrite() = runBlocking {
        var first = true
        val api = FakeFinanceApi(
            load = {
                if (first) {
                    first = false
                    ApiResult.Failure(
                        ApiFailureKind.SERVER,
                        retryable = true,
                        statusCode = 400,
                        serverCode = "DEVICE_REGISTRY_UNAVAILABLE",
                    )
                } else ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved"))
            },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)
        repository.load(session)
        assertTrue(repository.state.value is FinanceSyncState.Ready)
        assertEquals(2, api.loadCalls)
        assertEquals(0, api.saveCalls)
    }

    @Test
    fun writeTransportFailure_isNeverAutomaticallyRetried() = runBlocking {
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Failure(ApiFailureKind.NETWORK, retryable = true) },
        )
        val repository = repository(api)
        repository.load(session)

        repository.save(session, document)

        val state = repository.state.value as FinanceSyncState.Error
        assertEquals(ApiFailureKind.NETWORK, state.failure.kind)
        assertEquals(1, api.saveCalls)
    }

    @Test
    fun malformedCanonicalSuccess_isRejectedBeforeBecomingReady() = runBlocking {
        val malformed = CanonicalFinanceDocument(
            Json.parseToJsonElement(
                """{"seed":{},"state":{"events":[{"id":"dup","date":"2026-09-01","amount":1},{"id":"dup","date":"2026-09-02","amount":2}]}}""",
            ).jsonObject,
        )
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(malformed, "7", "saved")) },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)

        repository.load(session)

        val state = repository.state.value as FinanceSyncState.Error
        assertEquals(ApiFailureKind.MALFORMED_RESPONSE, state.failure.kind)
    }

    @Test
    fun logoutDuringRead_neverResurrectsOldOwnerFinanceState() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeFinanceApi(
            load = {
                entered.complete(Unit)
                release.await()
                ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved"))
            },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)
        val pending = launch { repository.load(session) }
        entered.await()
        repository.clear()
        release.complete(Unit)
        pending.join()
        assertTrue(repository.state.value is FinanceSyncState.Empty)
    }

    @Test
    fun logoutDuringWrite_neverPublishesAnOldOwnerRevision() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = {
                entered.complete(Unit)
                release.await()
                ApiResult.Success(CanonicalWriteReceipt("8", "after-logout"))
            },
        )
        val repository = repository(api)
        repository.load(session)
        val pending = async { repository.save(session, document) }
        entered.await()
        repository.clear()
        release.complete(Unit)
        assertNull(pending.await())
        assertTrue(repository.state.value is FinanceSyncState.Empty)
        assertEquals(1, api.saveCalls)
    }

    @Test
    fun newestReadWins_evenWhenOlderRequestCompletesLater() = runBlocking {
        val firstEntered = CompletableDeferred<Unit>()
        val firstRelease = CompletableDeferred<Unit>()
        var calls = 0
        val api = FakeFinanceApi(
            load = {
                calls += 1
                if (calls == 1) {
                    firstEntered.complete(Unit)
                    firstRelease.await()
                    ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "old"))
                } else {
                    ApiResult.Success(CanonicalFinanceEnvelope(document, "9", "new"))
                }
            },
            save = { ApiResult.Failure(ApiFailureKind.UNSUPPORTED_IN_SYNTHETIC_MODE) },
        )
        val repository = repository(api)
        val older = launch { repository.load(session) }
        firstEntered.await()
        repository.load(session)
        firstRelease.complete(Unit)
        older.join()
        assertEquals("9", (repository.state.value as FinanceSyncState.Ready).envelope.revision)
        assertEquals(2, api.loadCalls)
    }

    @Test
    fun concurrentSaves_neverSendTwoWritesAgainstSameRevision() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = {
                entered.complete(Unit)
                release.await()
                ApiResult.Success(CanonicalWriteReceipt("8", "saved"))
            },
        )
        val repository = repository(api)
        repository.load(session)
        val first = async { repository.save(session, document) }
        entered.await()
        assertNull(repository.save(session, document))
        release.complete(Unit)
        val result = first.await()
        assertEquals(repository.state.value, result)
        assertEquals(1, api.saveCalls)
        assertEquals("8", (repository.state.value as FinanceSyncState.Ready).envelope.revision)
    }

    @Test
    fun supersededWriteCannotOverrideNewerServerLoad() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var loadNumber = 0
        val api = FakeFinanceApi(
            load = {
                loadNumber += 1
                ApiResult.Success(CanonicalFinanceEnvelope(
                    document, if (loadNumber == 1) "7" else "9", "saved",
                ))
            },
            save = {
                entered.complete(Unit)
                release.await()
                ApiResult.Success(CanonicalWriteReceipt("8", "stale"))
            },
        )
        val repository = repository(api)
        repository.load(session)
        val oldWrite = launch { repository.save(session, document) }
        entered.await()
        repository.load(session)
        release.complete(Unit)
        oldWrite.join()
        assertEquals("9", (repository.state.value as FinanceSyncState.Ready).envelope.revision)
        assertEquals(1, api.saveCalls)
    }


    @Test
    fun rawMutableCandidateCannotBypassHistoricalLinkOrDisabledGroupValidation() = runBlocking {
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8", "saved-again")) },
        )
        val repository = repository(api)
        val badStates = listOf(
            """{"events":[],"customTransactions":[{"id":"legacy","date":"2026-08-22","type":"expense","amount":10,"accountId":"missing","recurringId":"missing"}]}""",
            """{"events":[{"id":"group","date":"2026-08-22","kind":"income","amount":5,"sharedPurchaseGroupId":"group"}]}""",
        )
        for (rawState in badStates) {
            repository.load(session)
            val candidate = document.copy(raw = document.raw.updated("state", Json.parseToJsonElement(rawState).jsonObject))
            repository.save(session, candidate)
            val failure = repository.state.value as FinanceSyncState.Error
            assertEquals(ApiFailureKind.INVALID_DATA, failure.failure.kind)
            assertEquals(document, failure.recoverableEnvelope?.document)
            assertEquals(0, api.saveCalls)
        }
        repository.load(session)
        repository.save(session, document)
        assertEquals(1, api.saveCalls)
        assertEquals("8", (repository.state.value as FinanceSyncState.Ready).envelope.revision)
    }

    private val atomicBase = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"updatedAt":"2026-12-01T00:00:00Z","seed":{
          "accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
          "snapshots":[{"date":"2026-12-01","balances":{"cash":200,"bank":100}}],
          "loans":[{"id":"loan","name":"Synthetic loan","accountingMode":"liability-repayment",
            "total":100,"installment":25,"installments":4,"day":"15",
            "principalBaseline":{"date":"2026-12-01","principal":80}}]},
          "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":[]}]},
            "events":[],"futureState":{"keep":true}},"futureRoot":{"opaque":42}}
    """.trimIndent()).jsonObject)
    private val atomicTime = "2026-12-08T12:00:00Z"
    private val groupedRecipe get() = AtomicSharedPurchaseMutation.replace(atomicBase,
        SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-08",5.0,2.5,"cash","bank",category="Food"),
        "group","own",atomicTime)
    private val liabilityRecipe get() = AtomicLoanLiabilityMutation.replace(atomicBase,
        ExplicitLoanPaymentDraft("payment","loan","2026-12-08","cash",25.37,20.10,4.27,1.0,0,"Food"),atomicTime)

    @Test
    fun reviewedAtomicCandidateMustBeTheExactRecipeAgainstTheReservedBaseline() {
        val group = groupedRecipe
        val liability = liabilityRecipe
        val grouped = group.applyCandidate(atomicBase)
        val loan = liability.applyCandidate(atomicBase)
        requireExactReviewedAtomicSave(atomicBase, grouped, group)
        requireExactReviewedAtomicSave(atomicBase, loan, liability)
        assertEquals(group,group.reviewedAtomicSaveRecipeOrNull())
        assertEquals(liability,liability.reviewedAtomicSaveRecipeOrNull())
        assertNull(DeleteCanonicalActivity("ordinary",atomicTime).reviewedAtomicSaveRecipeOrNull())
        val unrelated = atomicBase.copy(raw = atomicBase.raw.updated("state",
            atomicBase.state.updated("futureState",JsonPrimitive(false))))
        val replay = group.applyCandidate(unrelated)
        requireExactReviewedAtomicSave(unrelated,replay,group)
        assertThrows(IllegalArgumentException::class.java) {
            requireExactReviewedAtomicSave(unrelated,grouped,group)
        }
        val partial = grouped.copy(raw = grouped.raw.updated("state", grouped.state.updated("events",
            JsonArray(grouped.state.array("events").take(1)))))
        val piggyback = grouped.copy(raw = grouped.raw.updated("state",grouped.state.updated("futureState",JsonPrimitive(false))))
        val mixed = liability.applyCandidate(grouped)
        val alteredLoan = loan.copy(raw = loan.raw.updated("state",loan.state.updated("loanExtra",
            JsonObject(mapOf("loan" to JsonPrimitive(1))))))
        for (candidate in listOf(partial,piggyback,mixed,loan)) {
            assertThrows(IllegalArgumentException::class.java) {
                requireExactReviewedAtomicSave(atomicBase,candidate,group)
            }
        }
        for (candidate in listOf(alteredLoan,mixed,grouped)) {
            assertThrows(IllegalArgumentException::class.java) {
                requireExactReviewedAtomicSave(atomicBase,candidate,liability)
            }
        }
        val changedAnchor = atomicBase.copy(raw = atomicBase.raw.updated("state",atomicBase.state.updated("loanOverrides",
            JsonObject(mapOf("loan" to atomicBase.seed.array("loans").single().jsonObject.updated("principalBaseline",
                Json.parseToJsonElement("""{"date":"2026-12-01","principal":79}""").jsonObject))))))
        assertThrows(IllegalArgumentException::class.java) {
            requireExactReviewedAtomicSave(changedAnchor,loan,liability)
        }
    }

    @Test
    fun enabledGroupAndLiabilityWritersRequireExactReviewedRevision() = runBlocking {
        assertTrue(SHARED_PURCHASE_WRITES_ENABLED)
        assertTrue(LOAN_LIABILITY_WRITES_ENABLED)
        val group = groupedRecipe
        val liability = liabilityRecipe
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(atomicBase,"7","saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8","saved-again")) },
        )
        val repository = repository(api)
        for ((recipe,candidate) in listOf(group to group.applyCandidate(atomicBase),
            liability to liability.applyCandidate(atomicBase))) {
            requireExactReviewedAtomicSave(atomicBase,candidate,recipe)
            val wrongRecipe = if (recipe == group) liability else group
            val deniedReviews = listOf(null,wrongRecipe,DeleteCanonicalActivity("ordinary",atomicTime))
            for (review in deniedReviews) {
                repository.load(session)
                val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
                val result = repository.save(session,candidate,baseline,review) as FinanceSyncState.Error
                assertEquals(ApiFailureKind.INVALID_DATA,result.failure.kind)
                assertEquals(baseline,result.recoverableEnvelope)
                assertEquals(0,api.saveCalls)
            }
        }
        repository.load(session)
        val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
        val unrelated = atomicBase.copy(raw = atomicBase.raw.updated("state",atomicBase.state.updated("futureState",JsonPrimitive(false))))
        assertTrue(repository.save(session,unrelated,baseline) is FinanceSyncState.Ready)
        assertEquals(1,api.saveCalls)

        for ((index,recipe) in listOf(group,liability).withIndex()) {
            val writesBefore = 1 + index
            val candidate = recipe.apply(atomicBase)
            repository.load(session)
            val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
            val missingReview = repository.save(session,candidate,reviewedAtomicMutation = recipe) as FinanceSyncState.Error
            assertEquals(ApiFailureKind.INVALID_DATA,missingReview.failure.kind)
            assertEquals(writesBefore,api.saveCalls)
            repository.load(session)
            assertNull(repository.save(session,candidate,reviewed.copy(revision="6"),recipe))
            assertEquals(writesBefore,api.saveCalls)
            val piggyback = candidate.copy(raw = candidate.raw.updated("state",
                candidate.state.updated("futureState",JsonPrimitive(false))))
            assertTrue(repository.save(session,piggyback,reviewed,recipe) is FinanceSyncState.Error)
            assertEquals(writesBefore,api.saveCalls)
            repository.load(session)
            val result = repository.save(session,candidate,reviewed,recipe) as FinanceSyncState.Ready
            assertEquals("8",result.envelope.revision)
            assertEquals(candidate,result.envelope.document)
            assertEquals(writesBefore + 1,api.saveCalls)
        }
    }

    @Test
    fun enabledRecurringWritersRequireExactReviewedRevisionAndNoOrdinarySave() = runBlocking {
        assertTrue(RECURRING_CYCLE_WRITES_ENABLED)
        val baselineDoc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"}],
              "recurring":[{"id":"rent","name":"Rent","active":true,"amount":20,
                "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
                "amountMode":"fixed","priceHistory":[{"effectiveDate":"2026-11-01","amount":20,"amountMode":"fixed"}]}]},
              "state":{"events":[]}}
        """.trimIndent()).jsonObject)
        // A legacy undated definition is intentionally editable by ordinary status changes.
        // This matrix tests a genuinely protected dated definition instead.
        assertTrue("rent" in baselineDoc.expandedRecurringProtectedIds())
        val recipe = ReviewedRecurringCyclePayment.prepare(baselineDoc,
            RecurringCyclePaymentDraft("rent","2026-12-09","2026-11-30",false,"cash",5.0),
            "cycle",atomicTime)
        val source = requireNotNull(baselineDoc.canonicalRecurringEditSource("rent"))
        val price = ReviewedRecurringPriceEdit.prepare(baselineDoc,"rent",source,
            RecurringPriceChangeDraft("2027-01-01","2026-12-09",25.0),atomicTime)
        val definition = ReviewedRecurringDefinitionEdit.prepare(baselineDoc,"rent",source,
            RecurringDefinitionChange.Status("paused"),atomicTime)
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(baselineDoc,"7","saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8","saved-again")) },
        )
        val repository = repository(api)
        for ((index,reviewedRecipe) in listOf(recipe,price,definition).withIndex()) {
            val candidate = reviewedRecipe.apply(baselineDoc)
            requireExactReviewedAtomicSave(baselineDoc,candidate,reviewedRecipe)
            val wrongRecipe = if (reviewedRecipe == recipe) price else recipe
            for (review in listOf(null,wrongRecipe,AppendCanonicalEvent(recipe.event,atomicTime))) {
                repository.load(session)
                val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
                val outcome = repository.save(session,candidate,baseline,review)
                assertTrue("Protected recurring recipe $index must reject nonmatching review",outcome is FinanceSyncState.Error)
                val result = outcome as FinanceSyncState.Error
                assertEquals(ApiFailureKind.INVALID_DATA,result.failure.kind)
                assertEquals(baseline,result.recoverableEnvelope)
                assertEquals(index,api.saveCalls)
            }
            repository.load(session)
            val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
            assertNull(repository.save(session,candidate,reviewed.copy(revision="6"),reviewedRecipe))
            val noBaseline = repository.save(session,candidate,reviewedAtomicMutation=reviewedRecipe)
            assertTrue(noBaseline is FinanceSyncState.Error)
            repository.load(session)
            val piggyback = candidate.copy(raw=candidate.raw.updated("state",
                candidate.state.updated("unrelated",JsonPrimitive(true))))
            assertTrue(repository.save(session,piggyback,reviewed,reviewedRecipe) is FinanceSyncState.Error)
            assertEquals(index,api.saveCalls)
            repository.load(session)
            val result = repository.save(session,candidate,reviewed,reviewedRecipe) as FinanceSyncState.Ready
            assertEquals("8",result.envelope.revision)
            assertEquals(candidate,result.envelope.document)
            assertEquals(index + 1,api.saveCalls)
        }
    }

    @Test
    fun enabledAnalysisRequiresExactReviewedRevisionAndNoOrdinarySave() = runBlocking {
        assertTrue(EXPENSE_ANALYSIS_WRITES_ENABLED)
        val baselineDoc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"}]},
             "state":{"settings":{"categoryIdentities":{
               "food":{"id":"food","kind":"expense","label":"Food","aliases":[]}}},
               "events":[]}}
        """.trimIndent()).jsonObject)
        val identity = baselineDoc.settingsObject().obj("categoryIdentities").obj("food")
        val recipe = ReviewedExpenseAnalysisEdit.category(baselineDoc,"food",identity,null,
            CanonicalExpenseClass.NEEDS,atomicTime)
        val candidate = recipe.applyCandidate(baselineDoc)
        requireExactReviewedAtomicSave(baselineDoc,candidate,recipe)
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(baselineDoc,"7","saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8","saved-again")) },
        )
        val repository = repository(api)
        for (review in listOf(null,DeleteCanonicalActivity("ordinary",atomicTime))) {
            repository.load(session)
            val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
            val outcome = repository.save(session,candidate,baseline,review)
            assertTrue(outcome is FinanceSyncState.Error)
            val result = outcome as FinanceSyncState.Error
            assertEquals(ApiFailureKind.INVALID_DATA,result.failure.kind)
            assertEquals(baseline,result.recoverableEnvelope)
            assertEquals(0,api.saveCalls)
        }
        repository.load(session)
        val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
        assertNull(repository.save(session,candidate,reviewed.copy(revision="6"),recipe))
        assertTrue(repository.save(session,candidate,reviewedAtomicMutation=recipe) is FinanceSyncState.Error)
        repository.load(session)
        val piggyback = candidate.copy(raw=candidate.raw.updated("state",
            candidate.state.updated("unrelated",JsonPrimitive(true))))
        assertTrue(repository.save(session,piggyback,reviewed,recipe) is FinanceSyncState.Error)
        assertEquals(0,api.saveCalls)
        repository.load(session)
        val result = repository.save(session,recipe.apply(baselineDoc),reviewed,recipe) as FinanceSyncState.Ready
        assertEquals("8",result.envelope.revision)
        assertEquals(candidate,result.envelope.document)
        assertEquals(1,api.saveCalls)
        assertEquals(baselineDoc.state - "settings",result.envelope.document.state - "settings")
    }

    @Test
    fun rawRepositoryWritePreservesUnknownEventAndRejectsRemovalBeforeTransport() = runBlocking {
        val future = Json.parseToJsonElement("""{"id":"future","date":"2026-08-22","kind":"future_posting","amount":4,"futureField":{"keep":true}}""").jsonObject
        val baseline = document.copy(raw = document.raw.updated("state", document.state.updated(
            "events", kotlinx.serialization.json.JsonArray(listOf(future)))))
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(baseline, "7", "saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("8", "saved-again")) },
        )
        val repository = repository(api)
        repository.load(session)
        repository.save(session, document)
        assertEquals(ApiFailureKind.INVALID_DATA, (repository.state.value as FinanceSyncState.Error).failure.kind)
        assertEquals(0, api.saveCalls)
        repository.load(session)
        val unrelated = baseline.copy(raw = baseline.raw.updated("state", baseline.state.updated(
            "futureSetting", kotlinx.serialization.json.JsonPrimitive(true))))
        repository.save(session, unrelated)
        assertEquals(1, api.saveCalls)
        assertEquals(future, (repository.state.value as FinanceSyncState.Ready).envelope.document.state.array("events").single())
    }

    @Test
    fun staleReviewedRevisionCannotSendAgainstANewerSameDocument() = runBlocking {
        var revision = "7"
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, revision, "saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt("9", "saved-again")) },
        )
        val repository = repository(api)
        repository.load(session)
        val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
        revision = "8"
        repository.load(session)
        val fresh = (repository.state.value as FinanceSyncState.Ready).envelope
        assertNull(repository.save(session, document, expectedBaseline = reviewed))
        assertEquals(0, api.saveCalls)
        assertEquals(FinanceSyncState.Ready(fresh), repository.state.value)
        val accepted = repository.save(session, document, expectedBaseline = fresh) as FinanceSyncState.Ready
        assertEquals("9", accepted.envelope.revision)
        assertEquals(1, api.saveCalls)
    }

    @Test
    fun malformedOrNonSuccessorReceiptCannotAcknowledgeMoneyWrite() = runBlocking {
        var revision = "7"
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, "7", "saved")) },
            save = { ApiResult.Success(CanonicalWriteReceipt(revision, "receipt")) },
        )
        val repository = repository(api)
        for (invalid in listOf("7", "6", "9", "08", "malformed")) {
            revision = invalid
            repository.load(session)
            val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
            val result = repository.save(session, document, expectedBaseline = baseline) as FinanceSyncState.Error
            assertEquals(ApiFailureKind.MALFORMED_RESPONSE, result.failure.kind)
            assertEquals(baseline, result.recoverableEnvelope)
            assertEquals(result, repository.state.value)
        }
        assertEquals(5, api.saveCalls)
    }

    @Test
    fun exactReceiptLookingNewReadCannotBeMistakenForSupersededSaveResult() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var revision = "7"
        val api = FakeFinanceApi(
            load = { ApiResult.Success(CanonicalFinanceEnvelope(document, revision, "saved")) },
            save = {
                entered.complete(Unit)
                release.await()
                ApiResult.Success(CanonicalWriteReceipt("8", "saved"))
            },
        )
        val repository = repository(api)
        repository.load(session)
        val baseline = (repository.state.value as FinanceSyncState.Ready).envelope
        val first = async { repository.save(session, document, expectedBaseline = baseline) }
        entered.await()
        revision = "8"
        repository.load(session)
        val fresh = (repository.state.value as FinanceSyncState.Ready).envelope
        // The global state has exactly the shape of the expected receipt;
        // nevertheless it belongs to a newer read, not the suspended write.
        assertTrue(pendingBatchReceiptMatches(baseline, document, fresh))
        release.complete(Unit)
        assertNull(first.await())
        assertEquals(FinanceSyncState.Ready(fresh), repository.state.value)
        assertEquals(1, api.saveCalls)
    }

    @Test
    fun supersededValidationNeverStartsStaleMoneyTransport() = runBlocking {
        withTimeout(10_000) {
            // Control the validation suspension without sleeps or production data.
            val queued = Channel<Runnable>(Channel.UNLIMITED)
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    queued.trySend(block).getOrThrow()
                }
            }
            var revision = "7"
            val api = FakeFinanceApi(
                load = { ApiResult.Success(CanonicalFinanceEnvelope(document, revision, "saved")) },
                save = { ApiResult.Success(CanonicalWriteReceipt("8", "saved")) },
            )
            val repository = FinanceRepository(api, validationDispatcher = dispatcher)
            val initial = async { repository.load(session) }
            queued.receive().run()
            initial.await()
            val oldBaseline = (repository.state.value as FinanceSyncState.Ready).envelope
            val oldWrite = async { repository.save(session, document, expectedBaseline = oldBaseline) }
            val oldValidation = queued.receive()
            assertEquals(0, api.saveCalls)
            // A second mutation cannot reserve the same in-flight revision.
            assertNull(repository.save(session, document, expectedBaseline = oldBaseline))
            repository.clear()
            revision = "9"
            val freshRead = async { repository.load(session) }
            queued.receive().run()
            freshRead.await()
            oldValidation.run()
            assertNull(oldWrite.await())
            assertEquals(0, api.saveCalls)
            assertEquals("9", (repository.state.value as FinanceSyncState.Ready).envelope.revision)

            // Reservation cleanup must not prevent a later legitimate write.
            val freshBaseline = (repository.state.value as FinanceSyncState.Ready).envelope
            val nextWrite = async { repository.save(session, document, expectedBaseline = freshBaseline) }
            queued.receive().run()
            queued.receive().run()
            val result = nextWrite.await() as FinanceSyncState.Error
            assertEquals(ApiFailureKind.MALFORMED_RESPONSE, result.failure.kind)
            assertEquals(1, api.saveCalls)
            queued.close()
        }
    }

    private fun repository(api: FakeFinanceApi) = FinanceRepository(
        api = api,
        retryPolicy = FinanceRetryPolicy(maxReadAttempts = 2, readRetryDelayMillis = 0),
        retryDelay = {},
    )
}

private class FakeFinanceApi(
    private val load: suspend () -> ApiResult<CanonicalFinanceEnvelope>,
    private val save: suspend () -> ApiResult<CanonicalWriteReceipt>,
) : MyFinHubApi {
    var loadCalls: Int = 0
        private set
    var saveCalls: Int = 0
        private set

    override suspend fun loadFinanceData(session: AuthSession): ApiResult<CanonicalFinanceEnvelope> {
        loadCalls += 1
        return load()
    }

    override suspend fun saveMutableState(
        session: AuthSession,
        document: CanonicalFinanceDocument,
        expectedRevision: String,
    ): ApiResult<CanonicalWriteReceipt> {
        saveCalls += 1
        return save()
    }
}

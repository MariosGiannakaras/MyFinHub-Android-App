package app.myfinhub.android.core.network

import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.data.*
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*

/**
 * Only invoked by the hosted loopback runner against a freshly provisioned
 * synthetic owner. All four protected write families exercise the enabled
 * production repository path against the pinned, disposable loopback stack.
 * No production server or gate override is involved.
 */
internal suspend fun runDisposableFinanceParity(
    api: MyFinHubApi, session: AuthSession, baseline: CanonicalFinanceEnvelope,
) {
    check(System.getenv("RUNNER_ENVIRONMENT") == "github-hosted" &&
        System.getenv("GITHUB_ACTIONS") == "true" &&
        System.getenv("MYFINHUB_RUN_ISOLATED_FINANCE_PARITY") == "1")
    assertTrue(SHARED_PURCHASE_WRITES_ENABLED)
    assertTrue(LOAN_LIABILITY_WRITES_ENABLED)
    assertTrue(RECURRING_CYCLE_WRITES_ENABLED)
    var current = baseline
    val day = "2026-10-28"
    val asOf = "2026-10-31"
    val month = "2026-10"
    val cash = "qa-cash"
    val bank = "qa-bank-account"
    val person = "Synthetic explicit advance"
    val category = "Synthetic expense"
    val original = baseline.document
    val originalBalances = original.accountBalances(asOf)
    val originalFlow = original.monthlyFlow(month,asOf)
    fun now() = Instant.now().toString()
    fun <T> success(label: String, result: ApiResult<T>): T =
        (result as? ApiResult.Success<T>)?.value ?: error(
            "$label: finance request failed (${(result as? ApiResult.Failure)?.kind}, HTTP ${(result as? ApiResult.Failure)?.statusCode})")
    suspend fun write(label: String, candidate: CanonicalFinanceDocument) {
        val oldRevision = current.revision
        val receipt = success(label,api.saveMutableState(session,candidate,oldRevision))
        assertTrue("Candidate must advance revision",receipt.revision != oldRevision)
        current = success("parity readback",api.loadFinanceData(session))
        assertEquals(receipt.revision,current.revision)
    }
    suspend fun reject(candidate: CanonicalFinanceDocument, revision: String, reason: ApiFailureKind) {
        val before = current
        val history = success("parity history before denial",api.loadServerFinanceHistory(session))
        val result = api.saveMutableState(session,candidate,revision)
        assertTrue("Invalid or stale synthetic write must be rejected",result is ApiResult.Failure)
        assertEquals(reason,(result as ApiResult.Failure).kind)
        current = success("parity read after denial",api.loadFinanceData(session))
        assertEquals(before.revision,current.revision)
        assertEquals(before.document.raw,current.document.raw)
        assertEquals(history,success("parity history after denial",api.loadServerFinanceHistory(session)))
    }
    suspend fun reviewedWrite(recipe: CanonicalFinanceMutation, label: String) {
        val intent = PendingCanonicalMutationIntent.fromMutation(recipe,"qa-parity-$label")
        val durable = requireNotNull(intent.asMutation().reviewedAtomicSaveRecipeOrNull())
        val repository = FinanceRepository(api)
        repository.load(session)
        val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
        assertEquals(current,reviewed)
        val beforeHistory = success("$label history before",api.loadServerFinanceHistory(session))
        val candidate = applyValidatedPendingMutations(reviewed.document,listOf(intent))
        requireExactReviewedAtomicSave(reviewed.document,candidate,durable)
        val saved = repository.save(session,candidate,reviewed,durable) as FinanceSyncState.Ready
        assertEquals(reviewed.revision.toBigInteger() + java.math.BigInteger.ONE,saved.envelope.revision.toBigInteger())
        current = success("$label exact readback",api.loadFinanceData(session))
        assertEquals(saved.envelope.revision,current.revision)
        assertTrue("Complete reviewed receipt must survive server roundtrip",intent.isSatisfiedBy(current.document))
        assertTrue(reconcileSatisfiedPendingMutations(current.document,listOf(intent)).isEmpty())
        val afterHistory = success("$label history after",api.loadServerFinanceHistory(session))
        assertEquals(current.revision,afterHistory.financeRevision)
        assertTrue(beforeHistory.available && afterHistory.available)
        assertNotNull(afterHistory.currentPointId)
        assertNotEquals(beforeHistory.currentPointId,afterHistory.currentPointId)
    }
    suspend fun group(recipe: AtomicSharedPurchaseMutation) = reviewedWrite(recipe,"group")
    suspend fun liability(recipe: AtomicLoanLiabilityMutation) = reviewedWrite(recipe,"loan")
    fun row(id: String) = current.document.state.array("events").filterIsInstance<JsonObject>()
        .single { it.string("id") == id }
    // Deliberately model an older/malformed client for the loopback server
    // denial proof. The normal Android withMutableState guard stays intact.
    fun changeRows(transform: (JsonObject) -> JsonObject) = current.document.copy(raw =
        current.document.raw.updated("state",current.document.state.updated("events",JsonArray(
            current.document.state.array("events").map { transform(it as JsonObject) })))
            .updated("updatedAt",JsonPrimitive(now())))
    fun checkFlow(expenseCents: Long,cashCents: Long,bankCents: Long) {
        val flow = current.document.monthlyFlow(month,asOf)
        val balances = current.document.accountBalances(asOf)
        assertEquals(expenseCents,moneyToCents(flow.expense-originalFlow.expense))
        assertEquals(0L,moneyToCents(flow.income-originalFlow.income))
        assertEquals(cashCents,moneyToCents(balances.getValue(cash)-originalBalances.getValue(cash)))
        assertEquals(bankCents,moneyToCents(balances.getValue(bank)-originalBalances.getValue(bank)))
    }
    println("ISOLATED_FINANCE_STAGE=GROUPS")
    val different = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,day,5.0,2.5,cash,bank,
        category=category,note="Synthetic different-account return")
    val same = different.copy(reimbursementAccountId=cash,note="Synthetic same-account return")
    val pure = different.copy(grossAmount=5.0,thirdPartyAmount=5.0,category="",note="Synthetic pass-through")
    val advance = different.copy(mode=SharedPurchaseMode.ADVANCE,grossAmount=25.0,thirdPartyAmount=20.0,
        reimbursementAccountId=null,person=person,note="Synthetic advance")
    val stale = current.revision
    group(AtomicSharedPurchaseMutation.replace(current.document,different,"qa-parity-different","qa-parity-different-own",now()))
    checkFlow(250,-500,250)
    reject(current.document,stale,ApiFailureKind.REVISION_CONFLICT)
    group(AtomicSharedPurchaseMutation.replace(current.document,same,"qa-parity-same","qa-parity-same-own",now()))
    group(AtomicSharedPurchaseMutation.replace(current.document,pure,"qa-parity-pure",null,now()))
    group(AtomicSharedPurchaseMutation.replace(current.document,advance,"qa-parity-advance","qa-parity-advance-own",now()))
    checkFlow(1000,-3750,750)
    fun snapshot(id: String) = current.document.requireSharedPurchaseSnapshot(id)
    fun outstanding() = current.document.canonicalLendingPersonRows(asOf).singleOrNull { it.person == person }?.outstanding ?: 0.0
    assertEquals(20.0,outstanding(),0.00001)
    group(AtomicSharedPurchaseMutation.repay(current.document,snapshot("qa-parity-advance"),
        "qa-parity-repay-1","2026-10-29",8.0,bank,person,"Synthetic partial return",now()))
    assertEquals(12.0,outstanding(),0.00001)
    group(AtomicSharedPurchaseMutation.repay(current.document,snapshot("qa-parity-advance"),
        "qa-parity-repay-2","2026-10-30",12.0,bank,person,"Synthetic final return",now()))
    assertEquals(0.0,outstanding(),0.00001)
    checkFlow(1000,-3750,2750)
    val activity = projectCanonicalProduct(current.document,LocalDate.parse(asOf)).activityState.items
    for ((id,expected) in mapOf("qa-parity-different" to (500L to 250L),
        "qa-parity-same" to (500L to 250L), "qa-parity-pure" to (500L to 0L),
        "qa-parity-advance" to (2500L to 500L))) {
        assertEquals("One canonical Activity item per logical group",1,activity.count { it.id == id })
        val item = activity.single { it.id == id }
        val logical = requireNotNull(item.sharedPurchase)
        assertEquals(expected.first,logical.grossCents)
        assertEquals(expected.second,logical.personalCents)
        assertEquals(expected.second,moneyToCents(requireNotNull(item.financeExpenseContribution)))
        assertFalse(activity.any { it.id == "$id-own" })
    }
    reject(changeRows { row ->
        if (row.string("id") == "qa-parity-different") row.updated("sharedPurchaseGroupId",null) else row
    },current.revision,ApiFailureKind.INVALID_DATA)
    val reviewed = snapshot("qa-parity-different")
    group(AtomicSharedPurchaseMutation.replace(current.document,different.copy(grossAmount=6.0,thirdPartyAmount=3.0),
        reviewed.rootId,null,now(),reviewed))
    checkFlow(1050,-3850,2800)
    // Remove independent repayments explicitly before deleting their parent.
    for (id in listOf("qa-parity-repay-2","qa-parity-repay-1")) {
        group(AtomicSharedPurchaseMutation.removeRepayment(current.document,snapshot("qa-parity-advance"),row(id),now()))
    }
    for (id in listOf("qa-parity-different","qa-parity-same","qa-parity-pure","qa-parity-advance")) {
        group(AtomicSharedPurchaseMutation.remove(current.document,snapshot(id),now()))
    }
    checkFlow(0,0,0)
    assertEquals(0.0,outstanding(),0.00001)

    println("ISOLATED_FINANCE_STAGE=LOAN_FIXTURE")
    // Same exact synthetic loan shape already used by the accepted Web #704
    // real-stack proof. Its verified anchor precedes the payment.
    val loanId = "qa-parity-liability"
    val loan = Json.parseToJsonElement("""{"id":"qa-parity-liability","name":"Synthetic external loan","total":120,"installment":30,"installments":4,"accountingMode":"liability-repayment","principalBaseline":{"date":"2026-10-27","principal":100}}""").jsonObject
    // The existing Android metadata writer intentionally blocks creation or
    // replacement of verified principal anchors. This is a disposable fixture,
    // identical to the accepted Web #704 real-stack setup, not an Android
    // metadata-editor mutation or a relaxation of the production guard.
    val withLoan = current.document.copy(raw = current.document.raw.updated("state",
        current.document.state.updated("customLoans",JsonArray(current.document.state.array("customLoans") + loan)))
        .updated("updatedAt",JsonPrimitive(now())))
    val draft = ExplicitLoanPaymentDraft("qa-parity-payment",loanId,day,cash,25.37,20.10,4.27,1.0,0,category,
        note="Synthetic explicit loan payment")
    // Provision only the synthetic loan in a separate fixture revision. All
    // payment lifecycle changes below must cross the actual reviewed repository.
    write("synthetic loan fixture",withLoan)
    checkFlow(0,0,0)
    println("ISOLATED_FINANCE_STAGE=LOAN_CREATE")
    liability(AtomicLoanLiabilityMutation.replace(current.document,draft,now()))
    checkFlow(527,-2537,0)
    fun loanRow() = current.document.canonicalLoanBalanceRows(asOf).single { it.id == loanId }
    assertEquals(4,loanRow().remainingInstallments)
    assertEquals(79.9,(loanRow().principal as CanonicalLoanPrincipalProjection.Known).principal,0.00001)
    assertEquals(originalBalances["credit-card"],current.document.accountBalances(asOf)["credit-card"])
    val loanProjection = projectCanonicalProduct(current.document,LocalDate.parse(asOf))
    val loanActivity = loanProjection.activityState.items.single { it.id == draft.id }
    assertTrue(loanActivity.linkedLoanPayment)
    assertEquals(-25.37,loanActivity.amount,0.00001)
    assertEquals(1,loanProjection.moneyState.loanPaymentsById.getValue(loanId).size)
    println("ISOLATED_FINANCE_STAGE=LOAN_DENIAL")
    reject(changeRows { row ->
        if (row.string("id") == draft.id) row.updated("loanAllocation",null) else row
    },current.revision,ApiFailureKind.INVALID_DATA)
    println("ISOLATED_FINANCE_STAGE=LOAN_EDIT")
    liability(AtomicLoanLiabilityMutation.replace(current.document,
        draft.copy(gross=20.0,principal=18.0,interest=1.0,fee=1.0,completedInstallments=1),
        now(),row(draft.id)))
    checkFlow(200,-2000,0)
    assertEquals(3,loanRow().remainingInstallments)
    assertEquals(82.0,(loanRow().principal as CanonicalLoanPrincipalProjection.Known).principal,0.00001)
    println("ISOLATED_FINANCE_STAGE=LOAN_REMOVE")
    liability(AtomicLoanLiabilityMutation.remove(current.document,row(draft.id),now()))
    checkFlow(0,0,0)
    assertEquals(4,loanRow().remainingInstallments)
    assertEquals(100.0,(loanRow().principal as CanonicalLoanPrincipalProjection.Known).principal,0.00001)
    assertFalse(projectCanonicalProduct(current.document,LocalDate.parse(asOf)).activityState.items.any { it.id == draft.id })

    println("ISOLATED_FINANCE_STAGE=GROUP_SPLIT")
    val parts = Json.parseToJsonElement("""[
        {"id":"qa-part-one","kind":"expense","label":"First","category":"Synthetic expense","amount":1.25},
        {"id":"qa-part-two","kind":"expense","label":"Second","category":"Synthetic expense","amount":1.25}
    ]""") as JsonArray
    val splitId = "qa-parity-split"
    val ownId = "qa-parity-split-own"
    val splitDraft = different.copy(personalParts = parts, note = "Synthetic split personal share")
    group(AtomicSharedPurchaseMutation.replace(current.document, splitDraft, splitId, ownId, now()))
    checkFlow(250,-500,250)
    val split = row(ownId)
    assertEquals("split",split.string("kind"))
    assertEquals(2,split.array("parts").size)
    val splitProjection = projectCanonicalProduct(current.document,LocalDate.parse(asOf)).activityState.items
    assertEquals(1,splitProjection.count { it.id == splitId })
    assertFalse(splitProjection.any { it.id == ownId })
    assertEquals(250L,splitProjection.single { it.id == splitId }.sharedPurchase!!.personalCents)
    // Older clients must not change a personal child in isolation, even when
    // the total stays balanced and the child still looks like a valid split.
    reject(changeRows { row ->
        if (row.string("id") != ownId) row else row.updated("parts", JsonArray(
            row.array("parts").mapIndexed { index, part ->
                (part as JsonObject).updated("amount",JsonPrimitive(if (index == 0) 1.0 else 1.5))
            }))
    },current.revision,ApiFailureKind.INVALID_DATA)
    val revisedParts = JsonArray(parts.mapIndexed { index, part ->
        (part as JsonObject).updated("amount",JsonPrimitive(if (index == 0) 1.0 else 1.5))
    })
    group(AtomicSharedPurchaseMutation.replace(current.document,
        splitDraft.copy(personalParts = revisedParts),splitId,null,now(),snapshot(splitId)))
    checkFlow(250,-500,250)
    group(AtomicSharedPurchaseMutation.remove(current.document,snapshot(splitId),now()))
    checkFlow(0,0,0)

    println("ISOLATED_FINANCE_STAGE=CYCLE_FIXTURE")
    val serviceId = "qa-parity-recurring-cycle"
    val service = CreateCanonicalRecurring(serviceId,now(),CanonicalRecurringCreateDraft(
        name = "Synthetic recurring cycle", amount = 12.0, accountId = cash, category = category,
        day = 18, firstExpectedDate = "2026-10-18",
    )).newRow()
    // Establish the undated definition, then exercise the actual native
    // reviewed price recipe through the disposable bearer API, not raw dated setup.
    val fixture = current.document.copy(raw = current.document.raw.updated("state",
        current.document.state.updated("recurringCustom",JsonArray(
            current.document.state.array("recurringCustom") + service)))
        .updated("updatedAt",JsonPrimitive(now())))
    write("undated recurring fixture",fixture)
    suspend fun price(draft: RecurringPriceChangeDraft) {
        val source = requireNotNull(current.document.canonicalRecurringEditSource(serviceId))
        val recipe = ReviewedRecurringPriceEdit.prepare(current.document,serviceId,source,draft,now())
        reviewedWrite(recipe,"recurring-price")
    }
    price(RecurringPriceChangeDraft("2026-11-18","2026-10-17",14.99))
    fun serviceItem() = current.document.allCanonicalRecurringItems().single { it.id == serviceId }
    val due = LocalDate.parse("2026-10-18")
    val futureDue = LocalDate.parse("2026-11-18")
    val today = LocalDate.parse(asOf)
    assertEquals(12.0,serviceItem().canonicalRecurringPriceAt(due)!!.amount,0.00001)
    assertEquals(14.99,serviceItem().canonicalRecurringPriceAt(futureDue)!!.amount,0.00001)
    checkFlow(0,0,0)
    suspend fun cycle(recipe: ReviewedRecurringCyclePayment) = reviewedWrite(recipe,"recurring-cycle")
    val cycleId = "qa-parity-partial-cycle"
    val payment = RecurringCyclePaymentDraft(serviceId,day,due.toString(),false,cash,5.0,
        note = "Synthetic late partial payment")
    println("ISOLATED_FINANCE_STAGE=CYCLE_CREATE")
    cycle(ReviewedRecurringCyclePayment.prepare(current.document,payment,cycleId,now()))
    checkFlow(500,-500,0)
    assertEquals(day,row(cycleId).string("date"))
    assertEquals(due.toString(),row(cycleId).obj("recurringCycle").string("dueDate"))
    assertEquals(JsonPrimitive(false),row(cycleId).obj("recurringCycle")["settled"])
    assertEquals(7.0,current.document.recurringCycleRemaining(serviceItem(),due,today)!!,0.00001)
    val projectedPayment = projectCanonicalProduct(current.document,today).planState
        .recurringManageItems.single { it.id == serviceId }.actualPaymentHistory.single()
    assertEquals(day,projectedPayment.dateIso)
    assertEquals(due.toString(),projectedPayment.cycleDueDateIso)
    assertEquals(false,projectedPayment.cycleSettled)
    println("ISOLATED_FINANCE_STAGE=CYCLE_DENIAL")
    reject(changeRows { row ->
        if (row.string("id") == cycleId) row.updated("recurringCycle",null) else row
    },current.revision,ApiFailureKind.INVALID_DATA)
    val stripped = current.document.copy(raw = current.document.raw.updated("state",
        current.document.state.updated("recurringCustom",JsonArray(
            current.document.state.array("recurringCustom").map { element ->
                val row = element as JsonObject
                if (row.string("id") == serviceId) row.updated("priceHistory",null) else row
            }))).updated("updatedAt",JsonPrimitive(now())))
    reject(stripped,current.revision,ApiFailureKind.INVALID_DATA)
    // The protected native definition recipe must roundtrip without changing
    // either explicit cycle evidence or the full dated-price schedule.
    suspend fun definition(change: RecurringDefinitionChange) {
        val source = requireNotNull(current.document.canonicalRecurringEditSource(serviceId))
        val recipe = ReviewedRecurringDefinitionEdit.prepare(current.document,serviceId,source,change,now())
        val beforePayment = row(cycleId)
        val beforePrices = source.row["priceHistory"]
        reviewedWrite(recipe,"recurring-definition")
        assertEquals(beforePayment,row(cycleId))
        assertEquals(beforePrices,current.document.canonicalRecurringEditSource(serviceId)!!.row["priceHistory"])
        checkFlow(500,-500,0)
    }
    definition(RecurringDefinitionChange.Metadata("Synthetic renamed recurring",cash,category,null,
        "month",1,18,"2026-10-18",null))
    assertEquals("Synthetic renamed recurring",serviceItem().name)
    definition(RecurringDefinitionChange.Status("paused"))
    assertEquals("paused",serviceItem().effectiveStatus)
    definition(RecurringDefinitionChange.Status("stopped"))
    assertEquals("stopped",serviceItem().effectiveStatus)
    definition(RecurringDefinitionChange.Status("active"))
    assertEquals("active",serviceItem().effectiveStatus)
    println("ISOLATED_FINANCE_STAGE=CYCLE_EDIT")
    cycle(ReviewedRecurringCyclePayment.correct(current.document,row(cycleId),
        payment.copy(amount = 6.0,settled = true),now()))
    checkFlow(600,-600,0)
    assertEquals(0.0,current.document.recurringCycleRemaining(serviceItem(),due,today)!!,0.00001)
    assertEquals(14.99,serviceItem().canonicalRecurringPriceAt(futureDue)!!.amount,0.00001)
    println("ISOLATED_FINANCE_STAGE=CYCLE_REMOVE")
    cycle(ReviewedRecurringCyclePayment.remove(current.document,row(cycleId),now()))
    checkFlow(0,0,0)
    assertEquals(12.0,current.document.recurringCycleRemaining(serviceItem(),due,today)!!,0.00001)
    assertEquals(2,serviceItem().canonicalDatedPricePoints()!!.size)
    price(RecurringPriceChangeDraft("2026-11-18","2026-10-17",15.25,"variable",14.0,16.0))
    assertEquals(2,serviceItem().canonicalDatedPricePoints()!!.size)
    assertEquals(12.0,serviceItem().canonicalRecurringPriceAt(due)!!.amount,0.00001)
    assertEquals(15.25,serviceItem().canonicalRecurringPriceAt(futureDue)!!.amount,0.00001)
    assertEquals("estimated",serviceItem().canonicalRecurringPriceAt(futureDue)!!.confidence)
    checkFlow(0,0,0)
    assertFalse(projectCanonicalProduct(current.document,today).activityState.items.any { it.id == cycleId })

    println("ISOLATED_FINANCE_STAGE=EXPENSE_ANALYSIS")
    val analysisCategory = "Synthetic analytical category Android"
    val analysisId = "qa-parity-analysis-expense"
    assertTrue(EXPENSE_ANALYSIS_WRITES_ENABLED)
    // The pinned disposable fixture predates category trees. Establish its
    // existing flat catalog explicitly before exercising the real native editor.
    // Never use this fixture preparation in a production mutation.
    val fixtureSettings = current.document.settingsObject()
    if (fixtureSettings.array("expenseCategoryTree").isEmpty() &&
        fixtureSettings.array("expenseCategories").isNotEmpty()) {
        val tree = JsonArray(fixtureSettings.array("expenseCategories").map { label ->
            require(label is JsonPrimitive && label.isString)
            JsonObject(mapOf("name" to label,"subcategories" to JsonArray(emptyList())))
        })
        val prepared = current.document.copy(raw = current.document.raw.updated("state",
            current.document.state.updated("settings",fixtureSettings.updated("expenseCategoryTree",tree)))
            .updated("updatedAt",JsonPrimitive(now())))
        write("synthetic legacy taxonomy fixture",prepared)
    }
    println("ISOLATED_FINANCE_STAGE=ANALYSIS_TAXONOMY")
    write("stable analytical taxonomy", AddCanonicalCategoryTaxonomy("expense",analysisCategory,null,
        current.document.settingsObject(),now()).apply(current.document))
    fun analysisIdentity(): JsonObject = current.document.settingsObject().obj("categoryIdentities").values
        .filterIsInstance<JsonObject>().single { it.string("kind") == "expense" &&
            it.string("label") == analysisCategory }
    val identityId = requireNotNull(analysisIdentity().string("id"))
    val baselinePreferences = current.document.settingsObject()["expenseAnalysis"]
    fun prefs() = current.document.settingsObject().obj("expenseAnalysis")
    suspend fun analytical(recipe: ReviewedExpenseAnalysisEdit) {
        val queued = PendingCanonicalMutationIntent.fromMutation(recipe,"qa-parity-analysis")
        val durable = queued.asMutation() as ReviewedExpenseAnalysisEdit
        val before = current.document
        val candidate = durable.apply(before)
        requireExactReviewedAtomicSave(before,candidate,durable)
        assertTrue(queued.isSatisfiedBy(candidate))
        assertEquals(before.seed,candidate.seed)
        assertEquals(before.state - "settings",candidate.state - "settings")
        assertEquals(before.settingsObject() - "expenseAnalysis",candidate.settingsObject() - "expenseAnalysis")
        assertEquals(before.accountBalances(asOf),candidate.accountBalances(asOf))
        assertEquals(before.monthlyFlow(month,asOf),candidate.monthlyFlow(month,asOf))
        reviewedWrite(durable,"analysis")
        assertTrue(queued.isSatisfiedBy(current.document))
        assertEquals(current.document.raw,durable.apply(current.document).raw)
        assertEquals(before.accountBalances(asOf),current.document.accountBalances(asOf))
        assertEquals(before.monthlyFlow(month,asOf),current.document.monthlyFlow(month,asOf))
        val afterHistory = success("analysis history after",api.loadServerFinanceHistory(session))
        // Reconcile an ambiguous acknowledged write without a second write.
        val uncertain = queued.copy(syncState=PendingMutationSyncState.NEEDS_REVIEW)
        val reloaded = success("analysis ambiguous receipt readback",api.loadFinanceData(session))
        assertEquals(current.revision,reloaded.revision)
        assertTrue(uncertain.isSatisfiedBy(reloaded.document))
        assertTrue(reconcileSatisfiedPendingMutations(reloaded.document,listOf(uncertain)).isEmpty())
        assertEquals(afterHistory,success("analysis history after readback",api.loadServerFinanceHistory(session)))
    }
    fun allocation() = requireNotNull(current.document.canonicalExpenseAnalysis(month,asOf)).allocations
        .single { it.sourceId == "event:$analysisId" && it.partId == null }
    println("ISOLATED_FINANCE_STAGE=ANALYSIS_DEFAULT")
    analytical(ReviewedExpenseAnalysisEdit.category(current.document,identityId,analysisIdentity(),
        null,CanonicalExpenseClass.NEEDS,now()))
    val defaultPrefs = prefs()
    // Ordinary posting must retain owner-authored analytical metadata exactly.
    write("unrelated canonical expense",createCanonicalTransactionEntryMutation(current.document,
        CanonicalTransactionEntryDraft(kind="expense",date=day,amount=3.21,note="Synthetic analytical purchase",
            category=analysisCategory,accountId=cash),analysisId,now()).apply(current.document))
    assertEquals(defaultPrefs,prefs())
    assertEquals(CanonicalExpenseClass.NEEDS,allocation().classification)
    checkFlow(321,-321,0)
    val oldRevision = current.revision
    println("ISOLATED_FINANCE_STAGE=ANALYSIS_OVERRIDE")
    analytical(ReviewedExpenseAnalysisEdit.allocation(current.document,month,asOf,allocation(),
        CanonicalExpenseClass.UNCLASSIFIED,now()))
    assertEquals(CanonicalExpenseClass.UNCLASSIFIED,allocation().classification)
    reject(current.document,oldRevision,ApiFailureKind.REVISION_CONFLICT)
    val withoutPrefs = current.document.copy(raw = current.document.raw.updated("state",
        current.document.state.updated("settings",JsonObject(current.document.settingsObject() - "expenseAnalysis")))
        .updated("updatedAt",JsonPrimitive(now())))
    reject(withoutPrefs,current.revision,ApiFailureKind.INVALID_DATA)
    println("ISOLATED_FINANCE_STAGE=ANALYSIS_RENAME")
    val reviewedPrefs = prefs()
    val renamedCategory = "Synthetic analytical category renamed Android"
    write("category alias preservation",RenameCanonicalCategoryTaxonomy("expense",analysisCategory,null,
        renamedCategory,current.document.settingsObject(),now()).apply(current.document))
    assertEquals(reviewedPrefs,prefs())
    assertEquals(renamedCategory,allocation().category)
    assertEquals(CanonicalExpenseClass.UNCLASSIFIED,allocation().classification)
    println("ISOLATED_FINANCE_STAGE=ANALYSIS_CLEAR")
    analytical(ReviewedExpenseAnalysisEdit.allocation(current.document,month,asOf,allocation(),null,now()))
    assertEquals(CanonicalExpenseClass.NEEDS,allocation().classification)
    val renamedIdentity = current.document.settingsObject().obj("categoryIdentities").obj(identityId)
    analytical(ReviewedExpenseAnalysisEdit.category(current.document,identityId,renamedIdentity,
        CanonicalExpenseClass.NEEDS,null,now()))
    assertEquals(CanonicalExpenseClass.UNCLASSIFIED,allocation().classification)
    if (baselinePreferences == null) {
        assertTrue(prefs().obj("categoryDefaults").isEmpty())
        assertTrue(prefs().array("overrides").isEmpty())
    } else assertEquals(baselinePreferences,prefs())
    assertTrue("Deliberate clear keeps metadata object","expenseAnalysis" in current.document.settingsObject())
    checkFlow(321,-321,0)

    println("ISOLATED_FINANCE_STAGE=ANALYSIS_MOVE")
    val destination = "Synthetic analytical destination Android"
    val child = "Synthetic analytical child Android"
    val childEventId = "qa-parity-analysis-child"
    write("new destination category",AddCanonicalCategoryTaxonomy("expense",destination,null,
        current.document.settingsObject(),now()).apply(current.document))
    write("new child category",AddCanonicalCategoryTaxonomy("expense",child,renamedCategory,
        current.document.settingsObject(),now()).apply(current.document))
    val childIdentityId = requireNotNull(current.document.settingsObject().obj("categoryIdentities").values
        .filterIsInstance<JsonObject>().single { it.string("kind") == "expense" &&
            it.string("label") == child }.string("id"))
    fun childIdentity() = current.document.settingsObject().obj("categoryIdentities").obj(childIdentityId)
    fun childAllocation() = requireNotNull(current.document.canonicalExpenseAnalysis(month,asOf)).allocations
        .single { it.sourceId == "event:$childEventId" && it.partId == null }
    analytical(ReviewedExpenseAnalysisEdit.category(current.document,childIdentityId,childIdentity(),
        null,CanonicalExpenseClass.WANTS,now()))
    val childPrefs = prefs()
    write("historical child posting",createCanonicalTransactionEntryMutation(current.document,
        CanonicalTransactionEntryDraft(kind="expense",date=day,amount=1.09,note="Synthetic child allocation",
            category=renamedCategory,subcategory=child,accountId=cash),childEventId,now()).apply(current.document))
    assertEquals(CanonicalExpenseClass.WANTS,childAllocation().classification)
    val rawChildEvent = row(childEventId)
    write("move analytical identity",MoveCanonicalSubcategoryTaxonomy("expense",renamedCategory,child,
        destination,current.document.settingsObject(),now()).apply(current.document))
    assertEquals(childPrefs,prefs())
    assertEquals(rawChildEvent,row(childEventId))
    assertEquals(CanonicalExpenseClass.WANTS,childAllocation().classification)
    assertTrue(childIdentity().array("parentAliases").contains(JsonPrimitive(identityId)))

    println("ISOLATED_FINANCE_STAGE=ANALYSIS_RETIRE")
    write("retire analytical identity",RetireCanonicalCategoryTaxonomy("expense",destination,child,
        asOf,current.document.settingsObject(),now()).apply(current.document))
    assertEquals(childPrefs,prefs())
    assertEquals(rawChildEvent,row(childEventId))
    assertEquals(CanonicalExpenseClass.WANTS,childAllocation().classification)
    assertEquals(childIdentityId,childIdentity().string("id"))
    analytical(ReviewedExpenseAnalysisEdit.category(current.document,childIdentityId,childIdentity(),
        CanonicalExpenseClass.WANTS,null,now()))
    assertEquals(CanonicalExpenseClass.UNCLASSIFIED,childAllocation().classification)
    checkFlow(430,-430,0)

    // Web v1.7.7+ archives a person only for presentation. An Android
    // metadata save must preserve that field and the underlying receivable.
    println("ISOLATED_FINANCE_STAGE=LENDING_ARCHIVE")
    val archivedName = "Synthetic QA Receivable"
    val unarchived = current.document
    val originalPeople = unarchived.canonicalLendingPersonRows()
    assertTrue("Fixture must contain the archived person", originalPeople.any { it.person == archivedName })
    val originalDatedPeople = unarchived.canonicalLendingPersonRows(asOf)
    val originalEvents = requireNotNull(unarchived.state["events"])
    val originalSeed = requireNotNull(unarchived.raw["seed"])
    val originalArchive = unarchived.settingsObject()["archivedLendingPeople"]
    fun archiveCandidate(value: kotlinx.serialization.json.JsonElement?): CanonicalFinanceDocument {
        val document = current.document
        val settings = document.settingsObject().updated("archivedLendingPeople", value)
        return document.withMutableState(document.state.updated("settings", settings), now())
    }
    fun assertArchiveAccounting() {
        assertEquals(originalPeople, current.document.canonicalLendingPersonRows())
        assertEquals(originalDatedPeople, current.document.canonicalLendingPersonRows(asOf))
        assertTrue("Archive metadata must not change events",
            sameExpenseSnapshot(originalEvents, requireNotNull(current.document.state["events"])))
        assertTrue("Archive metadata must not change seed",
            sameExpenseSnapshot(originalSeed, requireNotNull(current.document.raw["seed"])))
        checkFlow(430,-430,0)
    }
    suspend fun archiveWrite(archived: Boolean) {
        val recipe = SetCanonicalLendingArchive(current.document.reviewLendingArchive(archivedName, archived), now())
        val intent = PendingCanonicalMutationIntent.fromMutation(recipe, "qa-archive-$archived")
        val repository = FinanceRepository(api)
        repository.load(session)
        val reviewed = (repository.state.value as FinanceSyncState.Ready).envelope
        assertEquals(current, reviewed)
        val candidate = applyValidatedPendingMutations(reviewed.document, listOf(intent))
        val saved = repository.save(session, candidate, reviewed) as FinanceSyncState.Ready
        current = success("archive exact readback", api.loadFinanceData(session))
        assertTrue(pendingBatchReceiptMatches(reviewed, candidate, current))
        assertEquals(saved.envelope.revision, current.revision)
        assertTrue(intent.isSatisfiedBy(current.document))
        assertTrue(reconcileSatisfiedPendingMutations(current.document, listOf(intent)).isEmpty())
    }
    val archive = JsonArray(listOf(JsonPrimitive(archivedName)))
    assertTrue(originalArchive == null || originalArchive == JsonArray(emptyList()))
    archiveWrite(true)
    assertEquals(archive, current.document.settingsObject()["archivedLendingPeople"])
    assertArchiveAccounting()
    val settings = current.document.settingsObject()
    val names = settings.obj("accountNames")
    val unrelated = settings.updated("accountNames", names.updated(cash, JsonPrimitive("Synthetic archive check")))
    write("unrelated metadata with archive", current.document.withMutableState(
        current.document.state.updated("settings", unrelated), now()))
    assertEquals(archive, current.document.settingsObject()["archivedLendingPeople"])
    assertArchiveAccounting()
    // Direct native API probes the accepted Web validation boundary; a malformed
    // archive must not advance revision or history or alter persisted data.
    reject(archiveCandidate(JsonPrimitive(archivedName)), current.revision, ApiFailureKind.INVALID_DATA)
    reject(archiveCandidate(JsonArray(listOf(JsonPrimitive(123)))), current.revision, ApiFailureKind.INVALID_DATA)
    archiveWrite(false)
    assertEquals(JsonArray(emptyList()), current.document.settingsObject()["archivedLendingPeople"])
    assertArchiveAccounting()
    if (originalArchive == null) write("restore absent archive fixture", archiveCandidate(null))
    assertEquals(originalArchive, current.document.settingsObject()["archivedLendingPeople"])
    assertArchiveAccounting()
    println("ISOLATED_LENDING_ARCHIVE=PASS")
}
 

/** Three measured metadata-only saves of a large, entirely synthetic mutable
 * ledger, after the existing parity proof. Fixture setup uses the unmeasured
 * client; never call this from production or a developer's real account.
 */
internal suspend fun runDisposableLargeFinanceTransport(
    setupApi: MyFinHubApi, measuredApi: MyFinHubApi, session: AuthSession,
) {
    check(System.getenv("RUNNER_ENVIRONMENT") == "github-hosted" &&
        System.getenv("GITHUB_ACTIONS") == "true" &&
        System.getenv("MYFINHUB_RUN_ISOLATED_FINANCE_PARITY") == "1")
    fun <T> success(label: String, result: ApiResult<T>): T =
        (result as? ApiResult.Success<T>)?.value ?: error(
            "$label: finance request failed (${(result as? ApiResult.Failure)?.kind}, HTTP ${(result as? ApiResult.Failure)?.statusCode})")
    val initial = success("large fixture baseline", setupApi.loadFinanceData(session))
    val original = initial.document
    val existing = original.state.array("events")
    val templateId = "qa-scale-0"
    val now = Instant.now().toString()
    val templateDocument = createCanonicalTransactionEntryMutation(original,
        CanonicalTransactionEntryDraft(kind = "expense", date = "2026-10-28", amount = 0.01,
            note = "Synthetic scale expense", category = "Synthetic expense", accountId = "qa-cash"),
        templateId, now).apply(original)
    val template = templateDocument.state.array("events").filterIsInstance<JsonObject>()
        .single { it.string("id") == templateId }
    val added = List(3_000) { index -> template.updated("id", JsonPrimitive("qa-scale-$index")) }
    check(existing.filterIsInstance<JsonObject>().none { it.string("id")?.startsWith("qa-scale-") == true })
    val expectedEvents = JsonArray(existing + added)
    val staged = original.withMutableState(original.state.updated("events", expectedEvents), now)
    val seedReceipt = success("large fixture seed", setupApi.saveMutableState(session, staged, initial.revision))
    var current = success("large fixture readback", setupApi.loadFinanceData(session))
    assertEquals(seedReceipt.revision, current.revision)
    // The pinned Web JSON serializer may represent Kotlin's 0.0 as 0.
    // Reuse the production receipt comparator: exact numeric equality, same
    // object fields, ordered arrays, and identical strings/booleans/nulls.
    val persistedEvents = requireNotNull(current.document.state["events"])
    assertTrue("Seeded events must preserve every field and ordered entry",
        sameExpenseSnapshot(expectedEvents, persistedEvents))
    val persistedSeed = requireNotNull(current.document.raw["seed"])
    assertTrue("Immutable seed must remain unchanged",
        sameExpenseSnapshot(requireNotNull(original.raw["seed"]), persistedSeed))

    repeat(3) { index ->
        val before = current.document
        val settings = before.settingsObject()
        val accountNames = settings.obj("accountNames")
        val label = "Synthetic scale metadata ${index + 1}"
        val nextSettings = settings.updated("accountNames", accountNames.updated("qa-cash", JsonPrimitive(label)))
        val candidate = before.withMutableState(before.state.updated("settings", nextSettings), Instant.now().toString())
        val receipt = success("large metadata save", measuredApi.saveMutableState(session, candidate, current.revision))
        assertEquals(current.revision.toBigInteger() + java.math.BigInteger.ONE, receipt.revision.toBigInteger())
        current = success("large metadata readback", measuredApi.loadFinanceData(session))
        assertEquals(receipt.revision, current.revision)
        // Subsequent reads come from the same server serialization path:
        // demand strict equality with the validated server-side baseline.
        assertTrue("Metadata save changed the persisted event array",
            persistedEvents == current.document.state["events"])
        assertTrue("Metadata save changed the immutable seed",
            persistedSeed == current.document.raw["seed"])
        assertEquals(label, current.document.settingsObject().obj("accountNames").string("qa-cash"))
    }
}

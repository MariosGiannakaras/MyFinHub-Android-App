package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The ordinary event kind and provenance are immutable; edit only its supported financial fields. */
data class CanonicalEventCorrectionFields(
    val amount: Double,
    val accountId: String? = null,
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
    val cardId: String? = null,
    val person: String? = null,
    val expectedReturnDate: String? = null,
    val parts: List<CanonicalTransactionSplitDraft> = emptyList(),
    val installmentCount: Int? = null,
) {
    internal fun toJson() = JsonObject(buildMap {
        put("amount", JsonPrimitive(amount))
        accountId?.let { put("accountId", JsonPrimitive(it)) }
        fromAccountId?.let { put("fromAccountId", JsonPrimitive(it)) }
        toAccountId?.let { put("toAccountId", JsonPrimitive(it)) }
        cardId?.let { put("cardId", JsonPrimitive(it)) }
        person?.let { put("person", JsonPrimitive(it)) }
        expectedReturnDate?.let { put("expectedReturnDate", JsonPrimitive(it)) }
        if (parts.isNotEmpty()) put("parts", canonicalSplitCorrectionRows(parts))
        installmentCount?.let { put("installmentCount", JsonPrimitive(it)) }
    })

    companion object {
        internal fun fromJson(raw: JsonObject) = CanonicalEventCorrectionFields(
            requireNotNull(raw.number("amount")), raw.string("accountId"), raw.string("fromAccountId"),
            raw.string("toAccountId"), raw.string("cardId"), raw.string("person"), raw.string("expectedReturnDate"),
            raw["parts"]?.let { rows ->
                (rows as JsonArray).map { splitCorrectionPart(it as JsonObject) }
            }.orEmpty(),
            raw["installmentCount"]?.let {
                val count = requireNotNull(raw.number("installmentCount"))
                require(count.isFinite() && count in 1.0..Int.MAX_VALUE.toDouble() && count % 1.0 == 0.0)
                count.toInt()
            },
        )
    }
}

data class CanonicalEventCorrection(
    val expected: JsonObject,
    val fields: CanonicalEventCorrectionFields,
    val expectedScheduled: JsonObject? = null,
    val reconciliationReview: JsonObject? = null,
) {
    internal fun toJson() = JsonObject(buildMap {
        put("expected", expected)
        put("fields", fields.toJson())
        expectedScheduled?.let { put("expectedScheduled", it) }
        reconciliationReview?.let { put("reconciliationReview", it) }
    })
    companion object {
        internal fun fromJson(raw: JsonObject) = CanonicalEventCorrection(
            requireNotNull(raw["expected"] as? JsonObject),
            CanonicalEventCorrectionFields.fromJson(requireNotNull(raw["fields"] as? JsonObject)),
            raw["expectedScheduled"]?.let { it as JsonObject },
            raw["reconciliationReview"]?.let { it as JsonObject },
        )
    }
}

internal val ordinaryEventAccountKinds = setOf("income", "refund", "lending", "repayment", "split")
internal val ordinaryEventTransferKinds = setOf("transfer", "withdrawal", "saving_cash_offset")
internal val ordinaryEventCardKinds = setOf("card_purchase", "card_payment")
private val commonKeys = setOf("id","kind","date","amount","note","category","subcategory","legs",
    "savingAmount","receivableDelta","creditDelta","source","createdAt","updatedAt","counterpartyId")

private fun correctionLeg(id: String, amount: Double) = JsonObject(mapOf(
    "accountId" to JsonPrimitive(id), "amount" to JsonPrimitive(amount),
))

/** Fail closed for unknown, ambiguous or unsupported linked historical shapes. */
internal fun canonicalEventCorrectionFields(raw: JsonObject): CanonicalEventCorrectionFields? =
    when {
        "loanId" in raw -> loanPaymentCorrectionFields(raw)
        raw.string("kind") == "expense" -> planExpenseCorrectionFields(raw)
        raw.string("kind") == "reconciliation" -> reconciliationCorrectionFields(raw)
        else -> ordinaryEventCorrectionFields(raw)
    }

private fun planExpenseCorrectionFields(raw: JsonObject): CanonicalEventCorrectionFields? = runCatching {
    require(raw.string("kind") == "expense")
    require(raw.keys.all { it in commonKeys || it in setOf("accountId", "recurringId") })
    require(raw["counterpartyId"] == null)
    val fields = CanonicalEventCorrectionFields.fromJson(raw)
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    LocalDate.parse(requireNotNull(raw.string("date")))
    require(raw.string("id")?.let { it.isNotBlank() && it == it.trim() } == true)
    val account = requireNotNull(fields.accountId)
    require(account.isNotBlank() && account == account.trim() && account != CREDIT_ACCOUNT_ID)
    if ("recurringId" in raw) require(raw.string("recurringId")?.let {
        it.isNotBlank() && it == it.trim()
    } == true)
    require(sameExpenseSnapshot(requireNotNull(raw["legs"]), JsonArray(listOf(correctionLeg(account, -amount)))))
    require(listOf("savingAmount", "receivableDelta", "creditDelta").all { raw[it] == null || raw.number(it) == 0.0 })
    fields
}.getOrNull()

/** Completion links are reverse references. Reject even one ambiguous or malformed owner. */
internal fun CanonicalFinanceDocument.completedScheduleSnapshots(): Map<String, JsonObject> {
    val schedules = state.array("scheduled").filterIsInstance<JsonObject>()
    val counts = schedules.groupingBy { it.string("id") }.eachCount()
    return schedules.filter { it.string("completedEventId") != null }
        .groupBy { requireNotNull(it.string("completedEventId")) }
        .mapNotNull { (eventId, rows) ->
            val row = rows.singleOrNull() ?: return@mapNotNull null
            val id = row.string("id")
            if (id.isNullOrBlank() || id != id.trim() || counts[id] != 1 ||
                row.string("status") != "completed" ||
                row.string("kind") !in setOf("expense", "income", "transfer") ||
                !runCatching { LocalDate.parse(requireNotNull(row.string("dueDate"))) }.isSuccess)
                null else eventId to row
        }.toMap()
}

private fun scheduleMatchesEvent(schedule: JsonObject, event: JsonObject): Boolean =
    schedule.string("kind") == event.string("kind") &&
        event.keys.none { it in setOf("recurringId", "loanId", "feeForEventId", "statementId", "counterpartyId") }

internal fun CanonicalFinanceDocument.scheduledCorrectionLinkMatches(correction: CanonicalEventCorrection): Boolean {
    val id = correction.expected.string("id") ?: return false
    val hasLink = state.array("scheduled").filterIsInstance<JsonObject>().any { it.string("completedEventId") == id }
    val expected = correction.expectedScheduled
    if (!hasLink) return expected == null
    val current = completedScheduleSnapshots()[id] ?: return false
    return expected != null && sameExpenseSnapshot(current, expected) &&
        scheduleMatchesEvent(current, correction.expected)
}

internal fun CanonicalFinanceDocument.correctedPlanExpense(
    correction: CanonicalEventCorrection, metadata: JsonObject, nowIso: String,
): PreparedCanonicalCreditStatementEvent {
    val original = requireNotNull(planExpenseCorrectionFields(correction.expected))
    val recurringId = correction.expected.string("recurringId")
    require(recurringId != null || correction.expectedScheduled != null)
    require(recurringId == null || allCanonicalRecurringItems().count { it.id == recurringId } == 1)
    val fields = correction.fields
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    val account = requireNotNull(fields.accountId)
    require(fields == CanonicalEventCorrectionFields(amount, accountId = account))
    val date = requireNotNull(metadata.string("date"))
    LocalDate.parse(date)
    if (fields == original && date == correction.expected.string("date")) {
        return PreparedCanonicalCreditStatementEvent(metadata.updated("updatedAt", JsonPrimitive(nowIso)),
            state.array("creditStatements"))
    }
    require(account.isNotBlank() && account == account.trim() && account != CREDIT_ACCOUNT_ID &&
        canonicalAccounts().singleOrNull { it.id == account }?.kind?.let { it != "credit" } == true) {
        "Διάλεξε διαθέσιμο λογαριασμό πληρωμής."
    }
    val candidate = metadata.updated("accountId", JsonPrimitive(account))
        .updated("amount", JsonPrimitive(amount))
        .updated("legs", JsonArray(listOf(correctionLeg(account, -amount))))
        .updated("updatedAt", JsonPrimitive(nowIso))
    require(planExpenseCorrectionFields(candidate) == fields)
    return PreparedCanonicalCreditStatementEvent(candidate, state.array("creditStatements"))
}

private fun ordinaryEventCorrectionFields(raw: JsonObject): CanonicalEventCorrectionFields? = runCatching {
    val kind = requireNotNull(raw.string("kind"))
    val fields = CanonicalEventCorrectionFields.fromJson(raw)
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    LocalDate.parse(requireNotNull(raw.string("date")))
    require(raw.string("id")?.let { it.isNotBlank() && it == it.trim() } == true)
    fun real(id: String?): String =
        requireNotNull(id).also { require(it.isNotBlank() && it == it.trim() && it != CREDIT_ACCOUNT_ID) }
    fun card(id: String?): String = requireNotNull(id).also { require(it.isNotBlank() && it == it.trim()) }
    val keys = when (kind) {
        "income", "refund" -> setOf("accountId")
        "split" -> setOf("accountId", "parts")
        "lending" -> setOf("accountId","person","expectedReturnDate")
        "repayment" -> setOf("accountId","person")
        "transfer", "withdrawal" -> setOf("fromAccountId","toAccountId")
        "saving_cash_offset" -> setOf("fromAccountId","toAccountId","savingSource")
        "card_purchase" -> setOf("cardId","statementId")
        "card_payment" -> setOf("fromAccountId","cardId","statementId")
        else -> error("Unsupported correction kind")
    }
    require(raw.keys.all { it in commonKeys || it in keys })
    if (kind == "split") {
        require(canonicalSplitCorrectionTotal(fields.parts) == exactPositivePurchaseCents(amount))
        require(sameExpenseSnapshot(requireNotNull(raw["parts"]), canonicalSplitCorrectionRows(fields.parts)))
    } else require(fields.parts.isEmpty())
    if (kind == "saving_cash_offset") require(raw.string("savingSource") == null ||
        raw.string("savingSource") in setOf("pay_and_save","manual_transfer","cash_offset"))
    if (kind in setOf("lending","repayment")) require(fields.person?.let { it.isNotBlank() && it == it.trim() } == true)
    fields.expectedReturnDate?.let { require(LocalDate.parse(it) >= LocalDate.parse(requireNotNull(raw.string("date")))) }
    if (kind in ordinaryEventCardKinds) card(fields.cardId)
    val expectedLegs = when (kind) {
        "income","refund","repayment" -> listOf(correctionLeg(real(fields.accountId),amount))
        "lending","split" -> listOf(correctionLeg(real(fields.accountId),-amount))
        "transfer","withdrawal","saving_cash_offset" -> {
            val from = real(fields.fromAccountId); val to = real(fields.toAccountId)
            require(from != to)
            listOf(correctionLeg(from,-amount),correctionLeg(to,amount))
        }
        "card_purchase" -> listOf(correctionLeg(CREDIT_ACCOUNT_ID,-amount))
        "card_payment" -> listOf(correctionLeg(real(fields.fromAccountId),-amount),correctionLeg(CREDIT_ACCOUNT_ID,amount))
        else -> error("Unsupported correction kind")
    }
    require(sameExpenseSnapshot(requireNotNull(raw["legs"]),JsonArray(expectedLegs)))
    for ((key,expected) in listOf(
        "savingAmount" to if (kind == "saving_cash_offset") amount else 0.0,
        "receivableDelta" to when(kind) { "lending" -> amount; "repayment" -> -amount; else -> 0.0 },
        "creditDelta" to when(kind) { "card_purchase" -> -amount; "card_payment" -> amount; else -> 0.0 },
    )) require(raw[key] == null || raw.number(key) == expected)
    fields
}.getOrNull()

internal fun CanonicalFinanceDocument.correctableEventSnapshots(): Map<String,JsonObject> {
    val events = state.array("events").filterIsInstance<JsonObject>()
    val blockedIds = sharedPurchaseProtectedEventIds() + events.mapNotNull { it.string("feeForEventId") }.toSet() +
        effectiveLegacyTransactions().map { it.id }
    val scheduledIds = state.array("scheduled").filterIsInstance<JsonObject>()
        .mapNotNull { it.string("completedEventId") }.toSet()
    val scheduleSnapshots = completedScheduleSnapshots()
    val recurringCounts by lazy { allCanonicalRecurringItems().groupingBy { it.id }.eachCount() }
    val statements = state.array("creditStatements").filterIsInstance<JsonObject>().groupBy { it.string("id") }
    val loanRows by lazy { canonicalLoanBalanceRows().groupBy { it.id } }
    return events.groupBy { it.string("id") }.mapNotNull { (id,rows) ->
        if (id == null || id in blockedIds) return@mapNotNull null
        val raw = rows.singleOrNull() ?: return@mapNotNull null
        val statementId = raw.string("statementId")
        val validStatement = statementId == null || (statementId.isNotBlank() &&
            statements[statementId]?.singleOrNull()?.string("cardId") == raw.string("cardId") &&
            raw.string("cardId") != null)
        val validLoan = raw.string("loanId")?.let { loanId ->
            loanRows[loanId]?.singleOrNull()?.let { loanPaymentKindMatches(raw, it) } == true
        } ?: true
        val recurringId = raw.string("recurringId")
        val validRecurring = recurringId == null || recurringCounts[recurringId] == 1
        val validSchedule = id !in scheduledIds ||
            scheduleSnapshots[id]?.let { scheduleMatchesEvent(it, raw) } == true
        val supportedExpense = raw.string("kind") != "expense" ||
            raw.string("loanId") != null || recurringId != null || id in scheduledIds
        if (validStatement && validLoan && validRecurring && validSchedule && supportedExpense &&
            canonicalEventCorrectionFields(raw) != null) id to raw else null
    }.toMap()
}

internal fun CanonicalFinanceDocument.uniqueCorrectableEvent(id: String): JsonObject? =
    correctableEventSnapshots()[id]

internal fun CanonicalFinanceDocument.correctedOrdinaryEvent(
    correction: CanonicalEventCorrection, metadata: JsonObject, nowIso: String,
): PreparedCanonicalCreditStatementEvent {
    val expected = correction.expected
    val currentFields = requireNotNull(ordinaryEventCorrectionFields(expected))
    val fields = correction.fields
    val kind = requireNotNull(expected.string("kind"))
    val id = requireNotNull(expected.string("id"))
    val date = requireNotNull(metadata.string("date"))
    LocalDate.parse(date)
    val amount = centsToMoney(exactPositivePurchaseCents(fields.amount))
    require(fields.installmentCount == null)
    require(kind == "split" || fields.parts.isEmpty()) { "Τα μέρη επιτρέπονται μόνο σε σύνθετη αγορά." }
    if (kind == "split") {
        require(fields.fromAccountId == null && fields.toAccountId == null && fields.cardId == null &&
            fields.person == null && fields.expectedReturnDate == null)
        require(canonicalSplitCorrectionTotal(fields.parts) == exactPositivePurchaseCents(amount)) {
            "Το ποσό πρέπει να ισούται με το σύνολο των μερών."
        }
        // Unchanged historical source and parts are safe for metadata-only edits.
        if (fields == currentFields && date == expected.string("date")) {
            return PreparedCanonicalCreditStatementEvent(metadata.updated("updatedAt", JsonPrimitive(nowIso)),
                state.array("creditStatements"))
        }
        val account = requireNotNull(fields.accountId)
        require(account.isNotBlank() && account == account.trim() && account != CREDIT_ACCOUNT_ID &&
            canonicalAccounts().filter { it.id == account }.singleOrNull()?.kind?.let { it != "credit" } == true) {
            "Διάλεξε διαθέσιμο λογαριασμό πληρωμής."
        }
        val candidate = metadata.updated("accountId", JsonPrimitive(account))
            .updated("amount", JsonPrimitive(amount))
            .updated("parts", canonicalSplitCorrectionRows(fields.parts))
            .updated("legs", JsonArray(listOf(correctionLeg(account, -amount))))
            .updated("updatedAt", JsonPrimitive(nowIso))
        require(canonicalEventCorrectionFields(candidate) == fields)
        return PreparedCanonicalCreditStatementEvent(candidate, state.array("creditStatements"))
    }
    val originalStatement = expected.string("statementId")
    require(kind != "card_payment" || originalStatement == null || fields.cardId == currentFields.cardId) {
        "Η συνδεδεμένη δήλωση δεν μπορεί να μεταφερθεί σε άλλη κάρτα."
    }
    require(expected.string("counterpartyId") == null || fields.person == currentFields.person) {
        "Το συνδεδεμένο πρόσωπο πρέπει να παραμείνει αμετάβλητο."
    }
    // A pure metadata edit preserves even an archived source or old statement link.
    if (fields == currentFields && date == expected.string("date")) {
        return PreparedCanonicalCreditStatementEvent(metadata.updated("updatedAt",JsonPrimitive(nowIso)),
            state.array("creditStatements"))
    }
    val without = withMutableState(state.updated("events",
        JsonArray(state.array("events").filterNot { (it as? JsonObject)?.string("id") == id })), nowIso)
    // The creation boundary is the authority for canonical identities, routes,
    // positive amounts and due dates; exclude the previous event for debt checks.
    val draft = CanonicalTransactionEntryDraft(
        kind = kind, date = date, amount = amount, note = metadata.string("note").orEmpty(),
        category = metadata.string("category"), subcategory = metadata.string("subcategory"),
        accountId = fields.accountId, fromAccountId = fields.fromAccountId, toAccountId = fields.toAccountId,
        cardId = fields.cardId, person = fields.person, expectedReturnDate = fields.expectedReturnDate,
        statementId = originalStatement.takeIf { kind == "card_payment" },
        savingSource = expected.string("savingSource"),
    )
    val built = (createCanonicalTransactionEntryMutation(without,draft,id,nowIso) as AppendCanonicalEvent).event
    require(canonicalEventCorrectionFields(built) == fields) { "Μη έγκυρη μορφή οικονομικής κίνησης." }
    if (kind == "repayment") {
        val debt = without.lendingOutstandingForPerson(requireNotNull(fields.person),date)
        require(debt.isFinite() && amount - debt <= 1e-8) { "Το ποσό υπερβαίνει την οφειλή." }
    }
    if (kind == "card_payment") {
        val cardId = requireNotNull(fields.cardId)
        val debt = without.creditDebtForCardAt(cardId,date)
        require(debt.isFinite() && amount - debt <= 1e-8) { "Το ποσό υπερβαίνει την οφειλή της κάρτας." }
        originalStatement?.let { statementId ->
            val statement = without.creditStatementViews(cardId,date).singleOrNull { it.id == statementId }
            require(statement != null && statement.remaining.isFinite() && amount - statement.remaining <= 1e-8) {
                "Η πληρωμή υπερβαίνει το υπόλοιπο της δήλωσης."
            }
        }
    }
    var candidate = metadata
    // Rebuild ledger facts only. Never apply the new-entry rules to historical
    // note/category or replace original provenance, ID or createdAt.
    for (field in listOf("amount","accountId","fromAccountId","toAccountId","cardId","person",
        "expectedReturnDate","legs","savingAmount","receivableDelta","creditDelta","statementId")) {
        candidate = candidate.updated(field,built[field])
    }
    candidate = candidate.updated("updatedAt",JsonPrimitive(nowIso))
    if (kind == "card_purchase") {
        val sameCardDate = fields.cardId == currentFields.cardId && date == expected.string("date")
        if (sameCardDate) return PreparedCanonicalCreditStatementEvent(
            candidate.updated("statementId",originalStatement?.let(::JsonPrimitive)), state.array("creditStatements"))
        val prepared = prepareCanonicalCreditStatementEvent(candidate,nowIso)
        val newStatementId = prepared.event.string("statementId")
        val configured = canonicalCards().singleOrNull { it.id == fields.cardId }?.statementConfiguration()
        require((configured == null || newStatementId != null) &&
            (newStatementId == null || prepared.statements.filterIsInstance<JsonObject>()
                .singleOrNull { it.string("id") == newStatementId }?.string("cardId") == fields.cardId)) {
            "Μη έγκυρη σύνδεση δήλωσης πιστωτικής."
        }
        return prepared
    }
    return PreparedCanonicalCreditStatementEvent(candidate,state.array("creditStatements"))
}

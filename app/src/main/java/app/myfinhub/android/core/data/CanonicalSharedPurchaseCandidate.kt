package app.myfinhub.android.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Isolated candidate contract pinned to Web #701. These previews are NOT
 * CanonicalFinanceMutation implementations, queue intents, or save endpoints.
 * Until upstream deployment is verified, the ordinary production mutation
 * boundary deliberately rejects all group changes (including these rows).
 */
internal enum class SharedPurchaseMode { IMMEDIATE, ADVANCE }

internal data class SharedPurchaseDraft(
    val mode: SharedPurchaseMode,
    val date: String,
    val grossAmount: Double,
    val thirdPartyAmount: Double,
    val paymentAccountId: String,
    val reimbursementAccountId: String? = null,
    val person: String? = null,
    val category: String = "",
    val subcategory: String? = null,
    val note: String = "",
    val counterpartyId: String? = null,
    /** Optional exact, explicitly reviewed expense-only allocation of the personal share. */
    val personalParts: JsonArray? = null,
)

internal data class SharedPurchaseSnapshot(
    val root: JsonObject,
    val own: JsonObject?,
    val repayments: List<JsonObject>,
) {
    val rootId: String get() = requireNotNull(root.text("id"))
    val thirdPartyCents: Long get() = root.positiveCents("amount")
    val personalCents: Long get() = own?.positiveCents("amount") ?: 0L
    val grossCents: Long get() = thirdPartyCents + personalCents
    val linkedOutstandingCents: Long get() =
        if (root.text("kind") == "lending") thirdPartyCents - repayments.sumOf { it.positiveCents("amount") } else 0L
}

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun positiveCents(value: Double): Long = requireNotNull(exactCanonicalMoneyCentsOrNull(value))
    .also { require(it > 0) { "Χρειάζεται θετικό ποσό σε ακριβή λεπτά ευρώ." } }
private fun JsonObject.positiveCents(key: String): Long {
    val raw = this[key] as? JsonPrimitive
    require(raw != null && !raw.isString) { "Μη έγκυρο ποσό." }
    return positiveCents(requireNotNull(number(key)))
}
private fun JsonObject.zeroOrAbsent(key: String): Boolean =
    key !in this || ((this[key] as? JsonPrimitive)?.isString == false && number(key) == 0.0)

private fun validId(id: String) { require(id.isNotBlank() && id == id.trim()) }
private fun date(value: String): LocalDate = lendingActionDate(value)
private fun timestamp(value: String): Instant = if (value.length == 10)
    date(value).atStartOfDay().toInstant(ZoneOffset.UTC) else Instant.parse(value)
private fun JsonObject.eventTime() = timestamp(requireNotNull(text("updatedAt")))
private fun JsonObject.requiredText(key: String): String = requireNotNull(text(key))
    .also { require(it.isNotBlank()) }
private fun JsonObject.legMatches(expected: List<Pair<String, Long>>): Boolean {
    val legs = this["legs"] as? JsonArray ?: return false
    return legs.size == expected.size && legs.zip(expected).all { (value, wanted) ->
        val leg = value as? JsonObject ?: return@all false
        val raw = leg["amount"] as? JsonPrimitive ?: return@all false
        !raw.isString && leg.text("accountId") == wanted.first &&
            leg.number("amount")?.let(::exactCanonicalMoneyCentsOrNull) == wanted.second
    }
}
private fun JsonObject.requireNo(vararg keys: String) { require(keys.none { it in this }) }
private fun JsonObject.validateBasePosting(allowPersonalParts: Boolean = false) {
    validId(requiredText("id"))
    date(requiredText("date"))
    positiveCents("amount")
    requireNo("funding", "feeForEventId", "cardId", "statementId", "loanId",
        "recurringId", "recurringCycle", "installmentCount", "savingSource")
    if (!allowPersonalParts) requireNo("parts")
    require(zeroOrAbsent("savingAmount") && zeroOrAbsent("creditDelta"))
}
/** Validate the physical #713 expense split without normalizing or losing wire
 * metadata. Never use a rounded amount or a partial subset as proof. */
private fun requirePersonalParts(raw: JsonElement?, personal: Long): List<JsonObject> {
    val parts = requireNotNull(raw as? JsonArray)
    require(personal > 0 && parts.size >= 2)
    val ids = mutableSetOf<String>()
    var total = 0L
    return parts.map { element ->
        val part = requireNotNull(element as? JsonObject)
        val id = part.requiredText("id")
        require(ids.add(id))
        part.requiredText("category")
        require("kind" !in part || part.text("kind") == "expense")
        require("recurringId" !in part && "recurringCycle" !in part)
        val cents = part.positiveCents("amount")
        require(cents <= personal - total) { "Τα επιμέρους ποσά ξεπερνούν το προσωπικό μερίδιο." }
        total += cents
        part
    }.also { require(total == personal) { "Τα επιμέρους ποσά πρέπει να συμφωνούν με το προσωπικό μερίδιο." } }
}

private fun CanonicalFinanceDocument.rawEventRows(): JsonArray =
    if ("events" !in state) JsonArray(emptyList()) else requireNotNull(state["events"] as? JsonArray)
private fun CanonicalFinanceDocument.legacyIdExists(id: String): Boolean =
    effectiveLegacyTransactions().any { it.id == id } ||
        (seed.array("transactions") + state.array("customTransactions")).filterIsInstance<JsonObject>()
            .any { it.string("id") == id }

/** Validate only the selected closure, preserving unrelated historical anomalies.
 * A missing/ambiguous root, duplicate ID, damaged member or bad repayment is not
 * an editable group. Never infer membership from text or identical amounts. */
internal fun CanonicalFinanceDocument.requireSharedPurchaseSnapshot(rootId: String): SharedPurchaseSnapshot {
    validId(rootId)
    val all = rawEventRows().filterIsInstance<JsonObject>()
    val members = all.filter { it.string("sharedPurchaseGroupId") == rootId }
    val root = requireNotNull(members.singleOrNull { it.text("id") == rootId })
    require(members.size in 1..2)
    val own = members.singleOrNull { it != root }
    val repayments = all.filter { it.string("repaymentForEventId") == rootId }
    val related = members + repayments
    val memberIds = members.map { it.requiredText("id") }.toSet()
    val relatedIds = related.map { it.requiredText("id") }.toSet()
    require(all.none { it.string("feeForEventId") in memberIds ||
        (it.string("repaymentForEventId") in relatedIds && it.string("repaymentForEventId") != rootId) })
    for (row in related) {
        row.validateBasePosting(allowPersonalParts = row == own && row.text("kind") == "split")
        val id = row.requiredText("id")
        require(all.count { it.string("id") == id } == 1 && !legacyIdExists(id))
        require(all.none { it != row && it.string("sharedPurchaseGroupId") == id && id != rootId })
    }
    for (row in members) {
        require(row.text("sharedPurchaseGroupId") == rootId)
        row.eventTime()
        row.requireNo("repaymentForEventId")
    }
    val third = root.positiveCents("amount")
    val rootDate = root.requiredText("date")
    val source: String
    root.requireNo("counterpartyId", "category", "subcategory")
    when (root.text("kind")) {
        "transfer" -> {
            root.requireNo("accountId", "expectedReturnDate")
            source = root.requiredText("fromAccountId")
            val target = root.requiredText("toAccountId")
            require(target != CREDIT_ACCOUNT_ID && root.zeroOrAbsent("receivableDelta"))
            require(root.legMatches(listOf(source to -third, target to third)))
        }
        "lending" -> {
            root.requireNo("fromAccountId", "toAccountId")
            source = root.requiredText("accountId")
            root.requiredText("person")
            if ("expectedReturnDate" in root) require(date(root.requiredText("expectedReturnDate")) >= date(rootDate))
            require(root.positiveCents("receivableDelta") == third)
            require(root.legMatches(listOf(source to -third)))
        }
        else -> error("Invalid shared purchase root.")
    }
    require(source != CREDIT_ACCOUNT_ID)
    if (own != null) {
        own.requireNo("fromAccountId", "toAccountId", "person", "expectedReturnDate")
        val ownCents = own.positiveCents("amount")
        when (own.text("kind")) {
            "expense" -> own.requiredText("category")
            "split" -> requirePersonalParts(own["parts"], ownCents)
            else -> error("Invalid personal posting kind.")
        }
        require(own.text("date") == rootDate &&
            own.text("accountId") == source && own.text("updatedAt") == root.text("updatedAt") &&
            own.zeroOrAbsent("receivableDelta") && own.legMatches(listOf(source to -ownCents)) &&
            ownCents <= MAX_SAFE_CANONICAL_CENTS - third)
    }
    var total = 0L
    for (row in repayments) {
        row.requireNo("sharedPurchaseGroupId", "fromAccountId", "toAccountId", "expectedReturnDate")
        val account = row.requiredText("accountId")
        val amount = row.positiveCents("amount")
        require(root.text("kind") == "lending" && row.text("kind") == "repayment" &&
            row.text("repaymentForEventId") == rootId && account != CREDIT_ACCOUNT_ID &&
            row.requiredText("date") >= rootDate &&
            row.requiredText("person").trim() == root.requiredText("person").trim() &&
            (row["receivableDelta"] as? JsonPrimitive)?.isString == false &&
            row.number("receivableDelta") == -centsToMoney(amount) &&
            row.legMatches(listOf(account to amount)) && amount <= third - total)
        total += amount
    }
    return SharedPurchaseSnapshot(root, own, repayments)
}

private fun CanonicalFinanceDocument.requireUniqueNewId(id: String) {
    validId(id)
    require(!legacyIdExists(id) && rawEventRows().filterIsInstance<JsonObject>().none { it.string("id") == id } &&
        id !in sharedPurchaseProtectedEventIds()) { "Το ID της κίνησης υπάρχει ή χρησιμοποιείται ήδη." }
}
private fun CanonicalFinanceDocument.requireRealAccount(id: String) {
    validId(id)
    require(id != CREDIT_ACCOUNT_ID && canonicalAccounts().singleOrNull { it.id == id }?.kind?.let { it != "credit" } == true) {
        "Ο λογαριασμός δεν είναι διαθέσιμος."
    }
}
private fun CanonicalFinanceDocument.requireCategory(draft: SharedPurchaseDraft, old: JsonObject?) {
    require(draft.category.isNotBlank())
    val category = draft.category.trim()
    val sub = draft.subcategory?.trim()?.takeIf(String::isNotBlank)
    if (old != null && old.text("category") == category && old.text("subcategory") == sub) return
    val tree = canonicalCategoryTaxonomy("expense")
    val flat = settingsObject().array("expenseCategories").mapNotNull { (it as? JsonPrimitive)?.content }
    if (tree.isNotEmpty()) {
        val row = requireNotNull(tree.singleOrNull { it.name == category }) { "Η κατηγορία δεν είναι διαθέσιμη." }
        require(sub == null || sub in row.subcategories)
    } else if (flat.isNotEmpty()) require(category in flat && sub == null)
}
private val ownedPostingFields = setOf("id", "kind", "date", "amount", "note", "category", "subcategory", "accountId",
    "fromAccountId", "toAccountId", "person", "expectedReturnDate", "counterpartyId", "legs",
    "savingAmount", "receivableDelta", "creditDelta", "sharedPurchaseGroupId", "repaymentForEventId", "updatedAt", "parts")

private fun posting(old: JsonObject?, id: String, kind: String, day: String, amount: Long, note: String, now: String,
                    legs: List<Pair<String, Long>>, receivable: Long = 0, attributes: Map<String, String?>): JsonObject =
    JsonObject(buildMap {
        if (old != null) putAll(old.filterKeys { it !in ownedPostingFields })
        else { put("source", JsonPrimitive("user")); put("createdAt", JsonPrimitive(now)) }
        put("id", JsonPrimitive(id)); put("kind", JsonPrimitive(kind)); put("date", JsonPrimitive(day))
        put("amount", JsonPrimitive(centsToMoney(amount))); put("note", JsonPrimitive(note.trim()))
        put("updatedAt", JsonPrimitive(now)); put("savingAmount", JsonPrimitive(0))
        put("creditDelta", JsonPrimitive(0)); put("receivableDelta", JsonPrimitive(centsToMoney(receivable)))
        put("legs", JsonArray(legs.mapIndexed { index, (account, cents) ->
            val previous = old?.array("legs")?.getOrNull(index) as? JsonObject
            // Do not discard unknown nested data or reassign it to another leg.
            val extra = previous?.filterKeys { it != "accountId" && it != "amount" }.orEmpty()
            require(extra.isEmpty() || (previous != null && previous.text("accountId") == account &&
                previous.number("amount") == centsToMoney(cents))) {
                "Η κίνηση περιέχει μη υποστηριζόμενα στοιχεία λογαριασμού."
            }
            JsonObject(extra + mapOf("accountId" to JsonPrimitive(account), "amount" to JsonPrimitive(centsToMoney(cents))))
        }))
        attributes.forEach { (key, value) -> if (value != null) put(key, JsonPrimitive(value)) }
    })

private fun CanonicalFinanceDocument.withCandidateEvents(rows: List<JsonElement>): CanonicalFinanceDocument =
    copy(raw = raw.updated("state", state.updated("events", JsonArray(rows))))

private fun CanonicalFinanceDocument.verifyExpected(expected: SharedPurchaseSnapshot): SharedPurchaseSnapshot {
    val fresh = requireSharedPurchaseSnapshot(expected.rootId)
    require(sameExpenseSnapshot(fresh.root, expected.root) &&
        (fresh.own == expected.own || fresh.own != null && expected.own != null && sameExpenseSnapshot(fresh.own, expected.own)) &&
        sameExpenseSnapshot(JsonArray(fresh.repayments), JsonArray(expected.repayments))) {
        "Η ομάδα ή οι επιστροφές άλλαξαν. Ανανέωσε πριν την επεξεργαστείς."
    }
    return fresh
}

private fun CanonicalFinanceDocument.requireAffectedLendingHistory(affected: List<JsonObject>) {
    requireValidLendingWriteOffHistory(affected)
    val people = affected.filter { it.text("kind") in setOf("lending","repayment") }
        .mapNotNull { it.text("person")?.trim()?.takeIf(String::isNotBlank) }.toSet()
    for (person in people) {
        val days = rawEventRows().filterIsInstance<JsonObject>().filter {
            it.text("person")?.trim() == person && (it.number("receivableDelta") ?: 0.0) < 0
        }.map { it.requiredText("date").also(::date) } +
            seed.array("lending").filterIsInstance<JsonObject>().filter { it.text("person")?.trim() == person }
                .flatMap { it.array("entries").filterIsInstance<JsonObject>() }
                .filter { (it.number("repaid") ?: 0.0) > 0 || (it.number("haircut") ?: 0.0) > 0 }
                .mapNotNull { it.text("date")?.takeIf { day -> runCatching { date(day) }.isSuccess } }
        require(lendingOutstandingForPerson(person) >= -1e-8 &&
            days.all { lendingOutstandingForPerson(person, it) >= -1e-8 }) {
            "Η αλλαγή θα δημιουργούσε αρνητική απαίτηση στο ιστορικό."
        }
    }
}

/** Atomically prepare the neutral root and optional personal posting.
 * Caller-supplied stable IDs/time make repeated offline recipe evaluation deterministic.
 * The current complete raw snapshot is compared before any edit. */
internal fun CanonicalFinanceDocument.previewSharedPurchase(
    draft: SharedPurchaseDraft, rootId: String, newOwnId: String?, nowIso: String,
    expected: SharedPurchaseSnapshot? = null,
): CanonicalFinanceDocument {
    date(draft.date)
    val now = Instant.parse(nowIso)
    val gross = positiveCents(draft.grossAmount)
    val third = positiveCents(draft.thirdPartyAmount)
    require(third <= gross)
    val personal = gross - third
    requireRealAccount(draft.paymentAccountId)
    val old = expected?.let { require(it.rootId == rootId); verifyExpected(it) }
    if (old == null) requireUniqueNewId(rootId)
    else require(now > old.root.eventTime())
    // A scalar editor cannot turn a categorized historical split into one expense.
    require(old?.own?.text("kind") != "split" || draft.personalParts != null) {
        "Η ομάδα χρειάζεται επεξεργασία των επιμέρους προσωπικών εξόδων."
    }
    require(draft.personalParts == null || personal > 0L)
    val kind = if (draft.mode == SharedPurchaseMode.IMMEDIATE) "transfer" else "lending"
    require(old == null || old.root.text("kind") == kind) { "Δεν επιτρέπεται αλλαγή τύπου της ομάδας." }
    val person = draft.person?.trim()?.takeIf(String::isNotBlank)
    val returnDate = old?.root?.text("expectedReturnDate")
    returnDate?.let { require(date(draft.date) <= date(it)) }
    val source = draft.paymentAccountId
    val rootAttributes = mutableMapOf<String,String?>("sharedPurchaseGroupId" to rootId, "person" to person)
    val rootLegs = when (draft.mode) {
        SharedPurchaseMode.IMMEDIATE -> {
            val target = requireNotNull(draft.reimbursementAccountId)
            requireRealAccount(target)
            rootAttributes["fromAccountId"] = source; rootAttributes["toAccountId"] = target
            listOf(source to -third, target to third)
        }
        SharedPurchaseMode.ADVANCE -> {
            require(person != null && draft.reimbursementAccountId == null)
            rootAttributes["accountId"] = source; rootAttributes["expectedReturnDate"] = returnDate
            listOf(source to -third)
        }
    }
    val root = posting(old?.root, rootId, kind, draft.date, third, draft.note, nowIso, rootLegs,
        receivable = if (kind == "lending") third else 0, attributes = rootAttributes)
    val next = mutableListOf(root)
    if (personal > 0) {
        val parts = draft.personalParts?.let { raw ->
            val previousParts = old?.own?.array("parts")?.filterIsInstance<JsonObject>().orEmpty()
            JsonArray(requirePersonalParts(raw, personal).map { part ->
                val previous = previousParts.singleOrNull { it.text("id") == part.text("id") }
                requireCategory(draft.copy(category = part.requiredText("category"),
                    subcategory = part.text("subcategory")), previous)
                // A surviving part retains unowned nested evidence. A caller may
                // explicitly remove a part, but cannot reinterpret its unknown fields.
                val owned = setOf("id", "label", "category", "subcategory", "amount", "kind")
                val extra = previous?.filterKeys { it !in owned }.orEmpty()
                require(extra.all { (key, value) -> key !in part || part[key] == value })
                JsonObject(extra + part).updated("kind", JsonPrimitive("expense"))
            })
        }
        if (parts == null) requireCategory(draft, old?.own)
        draft.counterpartyId?.let { id ->
            validId(id)
            require(state.array("counterparties").filterIsInstance<JsonObject>().singleOrNull { it.text("id") == id }
                ?.text("kind") == "merchant") { "Ο έμπορος δεν είναι πλέον διαθέσιμος." }
        }
        val ownId = old?.own?.requiredText("id") ?: requireNotNull(newOwnId).also { requireUniqueNewId(it) }
        require(ownId != rootId)
        val posting = posting(old?.own, ownId, if (parts == null) "expense" else "split",
            draft.date, personal, draft.note, nowIso, listOf(source to -personal),
            attributes = mapOf("sharedPurchaseGroupId" to rootId, "accountId" to source,
                "category" to draft.category.trim().takeIf { parts == null },
                "subcategory" to draft.subcategory?.trim()?.takeIf { parts == null && it.isNotBlank() },
                "counterpartyId" to draft.counterpartyId))
        next += if (parts == null) posting else posting.updated("parts", parts)
    } else require(draft.counterpartyId == null)
    val retained = rawEventRows().filterNot { old != null && (it as? JsonObject)?.text("sharedPurchaseGroupId") == rootId }
    return withCandidateEvents(retained + next).also {
        it.requireSharedPurchaseSnapshot(rootId)
        it.requireAffectedLendingHistory(listOfNotNull(old?.root, root))
    }
}

internal fun CanonicalFinanceDocument.previewRemoveSharedPurchase(expected: SharedPurchaseSnapshot): CanonicalFinanceDocument {
    val old = verifyExpected(expected)
    require(old.repayments.isEmpty()) { "Η προκαταβολή έχει συνδεδεμένες επιστροφές." }
    return withCandidateEvents(rawEventRows().filterNot {
        (it as? JsonObject)?.text("sharedPurchaseGroupId") == old.rootId
    }).also { it.requireAffectedLendingHistory(listOf(old.root)) }
}

/** An independent dated repayment. Editing cannot change its attribution or
 * silently convert an unrelated historical repayment into a linked repayment. */
internal fun CanonicalFinanceDocument.previewSharedAdvanceRepayment(
    expected: SharedPurchaseSnapshot, repaymentId: String, day: String, amount: Double,
    accountId: String, person: String, note: String, nowIso: String, expectedRepayment: JsonObject? = null,
): CanonicalFinanceDocument {
    val old = verifyExpected(expected)
    require(old.root.text("kind") == "lending")
    date(day)
    val now = Instant.parse(nowIso)
    val cents = positiveCents(amount)
    requireRealAccount(accountId)
    val actualPerson = old.root.requiredText("person").trim()
    require(person.trim() == actualPerson && day >= old.root.requiredText("date"))
    val former = old.repayments.singleOrNull { it.text("id") == repaymentId }
    if (expectedRepayment == null) requireUniqueNewId(repaymentId)
    else {
        require(former != null && sameExpenseSnapshot(former, expectedRepayment))
        require(now > former.eventTime())
    }
    val remaining = old.linkedOutstandingCents + (former?.positiveCents("amount") ?: 0)
    require(cents <= remaining) { "Η επιστροφή ξεπερνά το υπόλοιπο της συγκεκριμένης προκαταβολής." }
    val event = posting(former, repaymentId, "repayment", day, cents, note, nowIso, listOf(accountId to cents),
        receivable = -cents, attributes = mapOf("accountId" to accountId, "person" to actualPerson,
            "repaymentForEventId" to old.rootId))
    val retained = rawEventRows().filterNot { it == former }
    val without = withCandidateEvents(retained)
    without.validateLendingRepaymentReplay(event)
    return without.withCandidateEvents(retained + event).also {
        it.requireSharedPurchaseSnapshot(old.rootId)
        it.requireAffectedLendingHistory(listOfNotNull(former, event))
    }
}

/** Explicit, independent removal never deletes the original advance or changes attribution. */
internal fun CanonicalFinanceDocument.previewRemoveSharedAdvanceRepayment(
    expected: SharedPurchaseSnapshot, expectedRepayment: JsonObject,
): CanonicalFinanceDocument {
    val old = verifyExpected(expected)
    val repayment = requireNotNull(old.repayments.singleOrNull { it.text("id") == expectedRepayment.text("id") })
    require(sameExpenseSnapshot(repayment, expectedRepayment))
    return withCandidateEvents(rawEventRows().filterNot { it == repayment }).also {
        it.requireSharedPurchaseSnapshot(old.rootId)
        it.requireAffectedLendingHistory(listOf(repayment))
    }
}

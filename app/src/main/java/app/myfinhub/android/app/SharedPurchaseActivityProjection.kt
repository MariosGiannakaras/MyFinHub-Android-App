package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.canonicalCounterpartyDirectory
import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.core.data.SharedPurchaseSnapshot
import app.myfinhub.android.core.data.toSharedPurchaseReview
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivitySharedPurchase
import app.myfinhub.android.feature.activity.ActivitySharedPurchaseLeg
import kotlinx.serialization.json.JsonObject

internal fun CanonicalFinanceDocument.validSharedPurchaseSnapshots(): List<SharedPurchaseSnapshot> =
    state.array("events").filterIsInstance<JsonObject>()
        .filter { it.string("sharedPurchaseGroupId") == it.string("id") && it.string("id")?.isNotBlank() == true }
        .mapNotNull { it.string("id") }.distinct()
        .mapNotNull { rootId -> runCatching { requireSharedPurchaseSnapshot(rootId) }.getOrNull() }

/** Only a fully validated, uniquely represented closure can replace physical
 * rows in the presentation list. The underlying finance data, dated repayments,
 * contribution ordinals, and account calculations are never collapsed. */
internal fun projectSharedPurchaseActivity(
    document: CanonicalFinanceDocument,
    physical: List<ActivityItem>,
    accountNames: Map<String, String>,
): List<ActivityItem> {
    val groups = document.validSharedPurchaseSnapshots()
    if (groups.isEmpty()) return physical
    val byId = physical.groupBy(ActivityItem::id)
    val directory = document.canonicalCounterpartyDirectory()
    val replacements = mutableMapOf<String, ActivityItem>()
    val hiddenOwn = mutableSetOf<String>()

    fun rowFor(rawRow: JsonObject): ActivityItem? =
        byId[rawRow.string("id")]?.singleOrNull()?.takeIf { !it.isLegacyTransaction && it.sharedPurchaseReadOnly }

    for (group in groups) {
        val rootId = group.rootId
        val root = rowFor(group.root) ?: continue
        val own = group.own?.let(::rowFor)
        if (group.own != null && own == null) continue
        val repaymentRows = group.repayments.mapNotNull(::rowFor)
        if (repaymentRows.size != group.repayments.size) continue
        // Every expected source posting must be present in the physical projection.
        val immediate = group.root.string("kind") == "transfer"
        val person = group.root.string("person")?.takeIf(String::isNotBlank)
        val merchant = own?.counterpartyId?.let { id ->
            directory.singleOrNull { it.id == id && it.kind == "merchant" }?.displayName
        }
        val legs = buildList {
            listOfNotNull(group.root, group.own).forEach { posting ->
                val isRoot = posting.string("id") == rootId
                posting.array("legs").filterIsInstance<JsonObject>().forEachIndexed { index, leg ->
                    val id = requireNotNull(leg.string("accountId"))
                    val cents = requireNotNull(leg.number("amount")?.let(::exactCanonicalMoneyCentsOrNull))
                    val role = when {
                        !isRoot -> "Προσωπικό έξοδο"
                        immediate && index == 1 -> "Άμεση επιστροφή"
                        immediate -> "Πληρωμή για τρίτο"
                        else -> "Προκαταβολή"
                    }
                    add(ActivitySharedPurchaseLeg(requireNotNull(posting.string("id")), role, id,
                        accountNames[id] ?: id, cents))
                }
            }
        }
        val presentation = ActivitySharedPurchase(rootId, own?.id, immediate, group.grossCents,
            group.personalCents, group.thirdPartyCents, person, root.note, own?.note, merchant,
            legs, repaymentRows.map(ActivityItem::id), group.linkedOutstandingCents)
        // The signed operating contributions come from the original allocation engine.
        val members = listOfNotNull(root, own)
        val allocations = members.flatMap { it.categoryContributions.orEmpty().entries }
            .groupBy { it.key }.mapValues { (_, rows) -> rows.sumOf { it.value } }
        if (members.any { it.financeIncomeContribution == null || it.financeExpenseContribution == null ||
                it.categoryContributions == null }) continue
        val note = root.note.ifBlank { own?.note.orEmpty() }
        val review = group.toSharedPurchaseReview()
        replacements[rootId] = root.copy(
            title = note.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                ?: merchant ?: own?.category ?: presentation.modeLabel,
            note = note,
            amount = -group.grossCents / 100.0,
            accountLabel = legs.map { it.accountLabel }.distinct().joinToString(" → "),
            category = own?.category,
            subcategory = own?.subcategory,
            counterpartyId = own?.counterpartyId,
            counterpartyName = merchant,
            categoryContributions = allocations,
            // Retain original personal split parts in their source order. The
            // root remains a transfer/advance, not a second expense event.
            splitParts = own?.splitParts.orEmpty(),
            financeIncomeContribution = members.sumOf { requireNotNull(it.financeIncomeContribution) },
            financeExpenseContribution = members.sumOf { requireNotNull(it.financeExpenseContribution) },
            legAccountIds = legs.map { it.accountId }.filter { it != "credit-card" }.toSet(),
            hasCreditLedgerLeg = legs.any { it.accountId == "credit-card" },
            sharedPurchase = presentation,
            sharedPurchaseReview = review,
        )
        own?.let { hiddenOwn += it.id }
        repaymentRows.forEach { row ->
            replacements[row.id] = row.copy(sharedAdvanceRootId = rootId, sharedPartyName = person, sharedPurchaseReview = review)
        }
    }
    return physical.filterNot { it.id in hiddenOwn }.map { replacements[it.id] ?: it }
}

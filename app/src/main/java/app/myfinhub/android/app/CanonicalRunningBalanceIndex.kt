package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalLedgerLeg
import app.myfinhub.android.core.data.accountBalances
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.canonicalAccounts
import app.myfinhub.android.core.data.canonicalEvents
import app.myfinhub.android.core.data.effectiveLegacyTransactions
import app.myfinhub.android.core.data.centsToMoney
import app.myfinhub.android.core.data.moneyToCents
import app.myfinhub.android.core.data.obj
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.greekActivityLabelOrder
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Read-only after-row balances, not verified intraday chronology. Each day is
 * calculated on demand from the complete unfiltered canonical ledger and
 * reconciled to its closing/opening statements. Bounded cache belongs to one
 * immutable product revision; no persisted balance or invented timestamp.
 */
internal class CanonicalRunningBalanceIndex(
    private val document: CanonicalFinanceDocument,
    items: List<ActivityItem>,
    private val pendingChanges: Boolean = false,
) {
    private data class Key(val legacy: Boolean, val ordinal: Int, val id: String)
    private data class Row(val key: Key, val date: String, val legs: List<CanonicalLedgerLeg>)
    private fun ActivityItem.key() = Key(isLegacyTransaction, canonicalSourceOrdinal, id)
    private val accountCounts = document.canonicalAccounts().groupingBy { it.id }.eachCount()
    private val legacy = document.effectiveLegacyTransactions()
    private val events = document.canonicalEvents()
    private val sourceCounts = (legacy.map { it.id } + events.map { it.id }).groupingBy { it }.eachCount()
    private val snapshots = document.seed.array("snapshots").filterIsInstance<JsonObject>()
    private val blocked = pendingChanges || items.any { it.pendingSync }
    private val rows = if (blocked) emptyMap() else items.mapNotNull { item ->
        val legs = when {
            item.sharedPurchase != null -> item.sharedPurchase.legs.map {
                CanonicalLedgerLeg(it.accountId, centsToMoney(it.cents))
            }
            item.isLegacyTransaction -> {
                val tx = legacy.getOrNull(item.canonicalSourceOrdinal)
                    ?.takeIf { it.id == item.id && it.date == item.rawDate } ?: return@mapNotNull null
                when (tx.type) {
                    "transfer" -> if (!tx.fromAccountId.isNullOrBlank() && !tx.toAccountId.isNullOrBlank())
                        listOf(CanonicalLedgerLeg(tx.fromAccountId, -tx.amount),
                            CanonicalLedgerLeg(tx.toAccountId, tx.amount)) else emptyList()
                    "income", "expense", "adjustment" -> tx.accountId?.takeIf(String::isNotBlank)?.let {
                        listOf(CanonicalLedgerLeg(it, if (tx.type == "expense") -tx.amount else tx.amount))
                    }.orEmpty()
                    else -> emptyList()
                }
            }
            else -> events.getOrNull(item.canonicalSourceOrdinal)
                ?.takeIf { it.id == item.id && it.date == item.rawDate }?.legs ?: return@mapNotNull null
        }
        Row(item.key(), item.rawDate, legs)
    }.groupBy { it.date }
    private val days = linkedMapOf<String, Map<Key, Map<String, Double>>>()
    private val closes = linkedMapOf<String, Map<String, Double>>()
    private val maxCents = 9_007_199_254_740_991L

    private fun cents(value: Double): Long? = runCatching { moneyToCents(value) }
        .getOrNull()?.takeIf { it in -maxCents..maxCents }
    private fun plus(a: Long, b: Long): Long? = runCatching { Math.addExact(a, b) }
        .getOrNull()?.takeIf { it in -maxCents..maxCents }

    private fun close(date: String): Map<String, Double> {
        closes.remove(date)?.let { closes[date] = it; return it }
        val value = document.accountBalances(date)
        closes[date] = value
        if (closes.size > 64) closes.remove(closes.keys.first())
        return value
    }

    private fun calculate(date: String): Map<Key, Map<String, Double>> {
        val day = runCatching { LocalDate.parse(date) }.getOrNull()
            ?.takeIf { it.toString() == date && it.year in 1..9999 } ?: return emptyMap()
        val order = greekActivityLabelOrder()
        val daily = rows[date].orEmpty().sortedWith(
            Comparator { a, b ->
                val byId = order.compare(b.key.id, a.key.id)
                if (byId != 0) byId else a.key.legacy.compareTo(b.key.legacy)
            },
        )
        if (daily.isEmpty()) return emptyMap()
        val closing = close(date)
        val previous = if (day.year == 1 && day.dayOfYear == 1) emptyMap()
            else close(day.minusDays(1).toString())
        val anchor = snapshots.filter { it.string("date").orEmpty() <= date }
            .maxByOrNull { it.string("date").orEmpty() }
            ?.takeIf { it.string("date") == date }?.obj("balances")
        val balances = closing.mapNotNull { (id, value) -> cents(value)?.let { id to it } }.toMap().toMutableMap()
        val bad = mutableSetOf<String>()
        val net = mutableMapOf<String, Long>()
        for (row in daily) for (leg in row.legs) {
            val id = leg.accountId
            val delta = cents(leg.amount)
            val total = delta?.let { plus(net[id] ?: 0L, it) }
            if (sourceCounts[row.key.id] != 1 || total == null || id.isBlank() ||
                (id != "credit-card" && accountCounts[id] != 1) ||
                (id == "credit-card" && (accountCounts[id] ?: 0) > 1)) bad += id
            else net[id] = total
        }
        for ((id, delta) in net) {
            if (anchor?.containsKey(id) != true) {
                val opening = previous[id]?.let(::cents)
                if (opening == null || plus(opening, delta) != balances[id]) bad += id
            }
        }
        bad.forEach(balances::remove)
        return buildMap {
            for (row in daily) {
                val after = linkedMapOf<String, Double>()
                for (leg in row.legs) balances[leg.accountId]?.let {
                    after[leg.accountId] = centsToMoney(it)
                }
                if (sourceCounts[row.key.id] == 1) put(row.key, after)
                for (leg in row.legs) {
                    val id = leg.accountId
                    val before = balances[id]?.let { balance ->
                        cents(leg.amount)?.let { plus(balance, -it) }
                    }
                    if (before == null) balances.remove(id) else balances[id] = before
                }
            }
        }
    }

    fun after(item: ActivityItem): Map<String, Double> {
        if (blocked || item.pendingSync || item.canonicalSourceOrdinal < 0 ||
            sourceCounts[item.id] != 1) return emptyMap()
        val day = item.rawDate
        val cached = days.remove(day) ?: calculate(day)
        days[day] = cached
        if (days.size > 32) days.remove(days.keys.first())
        return cached[item.key()].orEmpty()
    }
}

/**
 * One immutable revision, created cheaply on Main. The first visible Activity
 * row/detail requests the index on a worker; subsequent lookups reuse its
 * bounded day caches. Serialize access because the index caches are mutable.
 * No global or persisted cache survives a product revision or owner boundary.
 */
internal class AsyncCanonicalRunningBalances(
    private val document: CanonicalFinanceDocument,
    private val items: List<ActivityItem>,
    private val pendingChanges: Boolean,
) {
    private val gate = Mutex()
    private var index: CanonicalRunningBalanceIndex? = null

    suspend fun after(item: ActivityItem): Map<String, Double> {
        if (pendingChanges || item.pendingSync || item.canonicalSourceOrdinal < 0) return emptyMap()
        return withContext(Dispatchers.Default) {
            gate.withLock {
                val current = index ?: CanonicalRunningBalanceIndex(document, items).also { index = it }
                current.after(item)
            }
        }
    }
}

package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.round
import kotlinx.serialization.json.JsonObject

/**
 * Native equivalent of Web dashboardAccountHistory: use movement-shaped daily balances and
 * re-anchor on every authoritative snapshot. Never fabricate zero balances ahead of a
 * first snapshot when later movement/snapshot evidence can reconstruct the opening period.
 */
fun dashboardHistoryStart(month: YearMonth): LocalDate =
    month.minusMonths(1).atEndOfMonth().minusDays(7)

fun CanonicalFinanceDocument.dashboardAccountHistory(
    accountIds: List<String>,
    start: LocalDate,
    end: LocalDate,
): Map<String, List<Double>> {
    val rows = accountIds.associateWith { emptyList<Double>() }
    if (accountIds.isEmpty() || end.isBefore(start)) return rows
    val startIso = start.toString()
    val endIso = end.toString()
    val snapshots = seed.array("snapshots").mapNotNull { it as? JsonObject }
        .filter { it.string("date").orEmpty() <= endIso }
        .sortedBy { it.string("date").orEmpty() }
    val prior = snapshots.lastOrNull { it.string("date").orEmpty() < startIso }
    val inRange = snapshots.filter { it.string("date").orEmpty() >= startIso }
    val first = inRange.firstOrNull()
    val deltaStart = prior?.string("date")?.let { LocalDate.parse(it).plusDays(1) } ?: start
    val deltaStartIso = deltaStart.toString()
    val eligible = accountIds.toSet()
    val deltas = accountIds.associateWith { mutableMapOf<String, Double>() }

    fun add(date: String, id: String?, delta: Double) {
        if (id !in eligible || date < deltaStartIso || date > endIso || delta == 0.0) return
        val bucket = deltas[id] ?: return
        bucket[date] = (bucket[date] ?: 0.0) + delta
    }
    // Use the canonical cash-leg contract rather than inventing one side of
    // incomplete transfers. Same-account historical transfers net to zero.
    effectiveLegacyTransactions().forEach { tx ->
        tx.legacyCashLegs().forEach { leg -> add(tx.date, leg.accountId, leg.amount) }
    }
    canonicalEvents().forEach { event ->
        event.legs.forEach { leg -> add(event.date, leg.accountId, leg.amount) }
    }
    // Every anchor uses the same canonical balance rules. Parse the source
    // ledger once rather than rebuilding it for every snapshot in the window.
    val balancesAt = prepareAccountBalanceReader()
    val closing = balancesAt(endIso)
    val anchored = inRange.map { it.string("date").orEmpty() }.distinct().associateWith { date ->
        if (date == endIso) closing else balancesAt(date)
    }
    val priorBalances = prior?.string("date")?.let(balancesAt)

    return accountIds.associateWith { id ->
        val changes = deltas.getValue(id)
        var running = when {
            prior != null -> (priorBalances?.get(id) ?: 0.0) +
                changes.filterKeys { it < startIso }.values.sum()
            first != null -> {
                val date = first.string("date").orEmpty()
                (anchored[date]?.get(id) ?: 0.0) -
                    changes.filterKeys { it <= date }.values.sum()
            }
            else -> (closing[id] ?: 0.0) - changes.values.sum()
        }
        val series = mutableListOf<Double>()
        var day = start
        while (!day.isAfter(end)) {
            val key = day.toString()
            running += changes[key] ?: 0.0
            anchored[key]?.get(id)?.let { running = it }
            if (day == end) running = closing[id] ?: running
            series.add(round(running * 100.0) / 100.0)
            day = day.plusDays(1)
        }
        series
    }
}

fun CanonicalFinanceDocument.dashboardPreviousMonthHistory(
    accountId: String,
    month: YearMonth,
    asOf: LocalDate,
): List<Double> {
    val previous = month.minusMonths(1)
    val end = previous.atDay(minOf(asOf.dayOfMonth, previous.lengthOfMonth()))
    return dashboardAccountHistory(listOf(accountId), previous.atDay(1), end)[accountId].orEmpty()
}

/** Calculate one shared window for all requested accounts instead of scanning the
 * same ledger/snapshots again for each Home card. No cache crosses a document revision.
 */
fun CanonicalFinanceDocument.dashboardBalanceChanges(
    accountIds: List<String>,
    asOf: LocalDate,
    days: Long = 30,
): Map<String, Double> =
    dashboardAccountHistory(accountIds, asOf.minusDays(days.coerceAtLeast(1)), asOf)
        .mapValues { (_, values) ->
            if (values.size < 2) 0.0 else round((values.last() - values.first()) * 100.0) / 100.0
        }

fun CanonicalFinanceDocument.dashboardBalanceChange(
    accountId: String,
    asOf: LocalDate,
    days: Long = 30,
): Double = dashboardBalanceChanges(listOf(accountId), asOf, days).getValue(accountId)

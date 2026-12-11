package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Accepted #713 read contract. The actual cash date never changes. */
internal fun strictRecurringDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value) }.getOrNull()
        ?.takeIf { it.year in 1..9999 && it.toString() == value }

private fun JsonObject.strictText(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.strictPrice(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.let { number(key) }
        ?.takeIf { it <= 1_000_000_000 && (exactCanonicalMoneyCentsOrNull(it) ?: 0L) > 0L }

internal data class CanonicalRecurringDatedPricePoint(
    val date: LocalDate,
    val price: CanonicalRecurringExpectedAmount,
)

private fun CanonicalRecurringItem.validatedRecurringPreset(): CanonicalRecurringExpectedAmount? =
    runCatching {
        require((exactCanonicalMoneyCentsOrNull(amount) ?: 0L) > 0L)
        canonicalExpectedAmount()
    }.getOrNull()

/** Validate the full schedule and its mirrored latest preset. Never infer a backfill. */
internal fun CanonicalRecurringItem.canonicalDatedPricePoints(): List<CanonicalRecurringDatedPricePoint>? {
    val rows = priceHistory as? JsonArray ?: return null
    if (rows.isEmpty() || rows.size > 240) return null
    val points = mutableListOf<CanonicalRecurringDatedPricePoint>()
    for (element in rows) {
        val point = element as? JsonObject ?: return null
        val day = point.strictText("effectiveDate")?.let(::strictRecurringDate) ?: return null
        if (points.lastOrNull()?.date?.let { day <= it } == true) return null
        val mode = point.strictText("amountMode") ?: return null
        val amount = point.strictPrice("amount") ?: return null
        val low = if ("estimateMin" in point) point.strictPrice("estimateMin") ?: return null else null
        val high = if ("estimateMax" in point) point.strictPrice("estimateMax") ?: return null else null
        val price = copy(amount = amount, amountMode = mode, estimateMin = low,
            estimateMax = high, estimateMinPresent = low != null, estimateMaxPresent = high != null,
            priceHistory = null).validatedRecurringPreset() ?: return null
        points += CanonicalRecurringDatedPricePoint(day, price)
    }
    return points.takeIf { it.last().price == validatedRecurringPreset() }
}

/** Select by obligation due date, not the cash posting date. */
internal fun CanonicalRecurringItem.canonicalRecurringPriceAt(
    due: LocalDate,
): CanonicalRecurringExpectedAmount? =
    if (priceHistory == null) validatedRecurringPreset()
    else canonicalDatedPricePoints()?.lastOrNull { it.date <= due }?.price

/**
 * The deployed forecast retains the nominal undated legacy preset even if
 * its optional variable range is incomplete. Keep that read-only compatibility
 * without presenting the invalid range as trusted or weakening dated/writer validation.
 */
internal fun CanonicalRecurringItem.canonicalRecurringForecastPriceAt(
    due: LocalDate,
): CanonicalRecurringExpectedAmount? {
    canonicalRecurringPriceAt(due)?.let { return it }
    if (priceHistory != null || !isVariableEstimate) return null
    return copy(estimateMin = null, estimateMax = null,
        estimateMinPresent = false, estimateMaxPresent = false).validatedRecurringPreset()
}

internal fun CanonicalFinanceDocument.hasExpandedRecurringProjection(item: CanonicalRecurringItem): Boolean =
    item.priceHistory != null || state.array("events").filterIsInstance<JsonObject>()
        .any { it.string("recurringId") == item.id && "recurringCycle" in it }

private fun CanonicalAttributedRecurringPayment.matches(item: CanonicalRecurringItem, due: LocalDate): Boolean {
    val day = effectiveCycleDate ?: return false
    val distance = (day.year - due.year) * 12 + day.monthValue - due.monthValue
    return if (hasCycleMetadata) distance == 0 else distance in 0 until item.recurrenceMonths
}

private fun List<CanonicalAttributedRecurringPayment>.explicitDates(due: LocalDate): List<LocalDate> =
    mapNotNull { it.cycleDueDate }.filter { YearMonth.from(it) == YearMonth.from(due) }.distinct().sorted()

private fun List<CanonicalAttributedRecurringPayment>.cycleDate(due: LocalDate): LocalDate =
    explicitDates(due).firstOrNull() ?: due

internal fun CanonicalFinanceDocument.recurringCycleRemaining(
    item: CanonicalRecurringItem, due: LocalDate, asOf: LocalDate,
    allowLegacyForecastPreset: Boolean = false,
): Double? {
    val all = canonicalAttributedRecurringPayments(item.id, asOf)
    if (all.any { it.invalidCycle }) return null
    val matching = all.filter { it.matches(item, due) }
    if (matching.any { it.settlesCycle }) return 0.0
    val dates = matching.explicitDates(due)
    if (dates.size > 1) return null
    val priceDate = dates.singleOrNull() ?: due
    val price = (if (allowLegacyForecastPreset) item.canonicalRecurringForecastPriceAt(priceDate)
        else item.canonicalRecurringPriceAt(priceDate)) ?: return null
    val expected = exactCanonicalMoneyCentsOrNull(price.amount) ?: return null
    var paid = 0L
    for (payment in matching) {
        val amount = payment.amount ?: return null
        val cents = exactCanonicalMoneyCentsOrNull(amount)?.takeIf { it > 0L } ?: return null
        // Exhausting an estimate without an explicit final settlement is unknown.
        if (cents >= expected - paid) return null
        paid += cents
    }
    return centsToMoney(expected - paid)
}

private fun YearMonth.atRecurringDay(day: Int): LocalDate = atDay(min(day.coerceAtLeast(1), lengthOfMonth()))
private fun LocalDate.advanceCycle(months: Int, anchorDay: Int): LocalDate? =
    runCatching { YearMonth.from(this).plusMonths(months.toLong()).atRecurringDay(anchorDay) }
        .getOrNull()?.takeIf { it.year in 1..9999 && it > this }

internal data class ExpandedRecurringCycles(
    val next: LocalDate?,
    val overdue: List<LocalDate>,
    val asOf: LocalDate,
    val anchorDay: Int?,
    private val payments: List<CanonicalAttributedRecurringPayment>,
) {
    fun forecastDates(item: CanonicalRecurringItem, end: LocalDate): List<LocalDate> {
        val dates = overdue.toMutableList()
        var cursor = next
        val day = anchorDay ?: cursor?.dayOfMonth ?: return dates.distinct().sorted()
        var guard = 0
        while (cursor != null && YearMonth.from(cursor) <= YearMonth.from(end) && guard++ <= 120) {
            val due = payments.cycleDate(cursor)
            if (due in asOf..end) dates += due
            cursor = cursor.advanceCycle(item.recurrenceMonths, day)
        }
        return dates.distinct().sorted()
    }
}

/** Explicit cycles are independent of posting months. Old linked charges
 * use nonoverlapping fallback windows. Overdue carry is evidence-bounded. */
internal fun CanonicalFinanceDocument.expandedRecurringCycles(
    item: CanonicalRecurringItem, asOf: LocalDate,
): ExpandedRecurringCycles {
    val payments = canonicalAttributedRecurringPayments(item.id, asOf)
    fun result(next: LocalDate?, overdue: List<LocalDate>, day: Int?) =
        ExpandedRecurringCycles(next, overdue.distinct().sorted(), asOf, day, payments)
    if (item.effectiveStatus != "active" || payments.any { it.invalidCycle }) return result(null, emptyList(), null)
    val first = item.firstExpectedDate?.let(::strictRecurringDate)
    fun paid(due: LocalDate) = payments.any { it.settlesCycle && it.matches(item, due) }
    val explicit = payments.filter { it.hasCycleMetadata && !it.settlesCycle }
        .mapNotNull { it.cycleDueDate }.filter { it < asOf && !paid(it) }
    if (item.recurrenceMonths == 1) {
        val day = canonicalTypicalRecurringPaymentDay(item, asOf)?.takeIf { it > 0 }
        if (day == null) return result(first, explicit, first?.dayOfMonth)
        val month = YearMonth.from(asOf)
        var next = when {
            first != null && first > asOf && YearMonth.from(first) != month -> first
            first != null && first > asOf && !paid(first) && payments.cycleDate(first) >= asOf -> first
            else -> month.atRecurringDay(day)
        }
        // A future first cycle in another month keeps its configured day even
        // when earlier history has a different typical day.
        val nextAnchorDay = if (first != null && first > asOf &&
            YearMonth.from(first) != month) first.dayOfMonth else day
        var guard = 0
        while ((payments.cycleDate(next) < asOf || paid(next)) && guard++ < 240) {
            next = next.advanceCycle(1, nextAnchorDay) ?: return result(null, explicit, day)
        }
        val nextDate = payments.cycleDate(next).takeIf { it >= asOf && !paid(it) }
        val overdue = explicit.toMutableList()
        if (first == null || first <= asOf) {
            val previous = month.minusMonths(1)
            val previousDue = payments.cycleDate(first?.takeIf { YearMonth.from(it) == previous }
                ?: previous.atRecurringDay(day))
            val evidence = first?.let { YearMonth.from(it) == previous } == true ||
                payments.any { it.cycleDueDate?.let(YearMonth::from) == previous ||
                    it.effectiveCycleDate?.let(YearMonth::from)?.let { m -> m < previous } == true }
            if (evidence && (first == null || first <= previousDue) && !paid(previousDue)) overdue += previousDue
            val current = payments.cycleDate(first?.takeIf { YearMonth.from(it) == month && payments.isEmpty() }
                ?: month.atRecurringDay(day))
            if (current < asOf && (first == null || first <= current) && !paid(current)) overdue += current
        }
        return result(nextDate, overdue.distinctBy { YearMonth.from(it) }, day)
    }
    val anchor = first ?: payments.firstOrNull()?.effectiveCycleDate ?: return result(null, explicit, null)
    val day = anchor.dayOfMonth
    var next = anchor
    var previous: LocalDate? = null
    var guard = 0
    while (payments.cycleDate(next) <= asOf && guard++ < 240) {
        previous = payments.cycleDate(next)
        next = next.advanceCycle(item.recurrenceMonths, day) ?: return result(null, explicit, day)
    }
    if (payments.cycleDate(next) <= asOf) return result(null, explicit, day)
    val overdue = explicit + listOfNotNull(previous?.takeIf { it < asOf && !paid(it) })
    guard = 0
    while (paid(next) && guard++ < 240) {
        next = next.advanceCycle(item.recurrenceMonths, day) ?: return result(null, overdue, day)
    }
    val upcoming = previous?.takeIf { it == asOf && !paid(it) }
        ?: payments.cycleDate(next).takeUnless { paid(it) }
    return result(upcoming, overdue.distinctBy { YearMonth.from(it) }, day)
}

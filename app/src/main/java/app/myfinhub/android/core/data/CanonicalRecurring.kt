package app.myfinhub.android.core.data

import java.text.Collator
import java.util.Locale
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement

/** Web recurring.ts/recurringCadence.ts identity and cadence, without a second finance store. */
data class CanonicalRecurringItem(
    val id: String,
    val name: String,
    val amount: Double,
    val accountId: String,
    val category: String,
    val note: String,
    val active: Boolean,
    val status: String?,
    val day: Int?,
    val firstExpectedDate: String?,
    val recurrenceUnit: String?,
    val recurrenceInterval: Int,
    val logoAssetKey: String? = null,
    val source: String? = null,
    val endDate: String? = null,
    val amountMode: String = "fixed",
    val estimateMin: Double? = null,
    val estimateMax: Double? = null,
    /** Web recurring item category ownership, preserved per physical record. */
    val subcategory: String? = null,
    /** Append-only projection metadata so existing positional constructors remain compatible. */
    val estimateMinPresent: Boolean = false,
    val estimateMaxPresent: Boolean = false,
    val priceHistory: JsonElement? = null,
) {
    /** Web estimate is not an actual paid amount. Never treat it as a settled transaction. */
    val isVariableEstimate: Boolean get() = amountMode == "variable"
    val effectiveStatus: String
        get() = if (!active) {
            if (status == "paused") "paused" else "stopped"
        } else status ?: "active"

    val recurrenceMonths: Int
        get() = if (recurrenceUnit == "year") recurrenceInterval * 12 else recurrenceInterval
    val monthlyEquivalent: Double get() = amount / recurrenceMonths

    // Exact Web recurringCadenceLabel wording and fallback interval semantics.
    val cadenceLabel: String get() = if (recurrenceUnit == "year") {
        if (recurrenceInterval == 1) "Κάθε χρόνο" else "Κάθε $recurrenceInterval χρόνια"
    } else when (recurrenceInterval) {
        1 -> "Κάθε μήνα"
        6 -> "Κάθε 6 μήνες"
        else -> "Κάθε $recurrenceInterval μήνες"
    }
}

/**
 * Read-only Web recurringVariable.ts recurringExpectedAmount parity.
 * Invalid imported records remain inspectable, but must never be presented as
 * a trusted fixed amount or a valid variable range.
 */
data class CanonicalRecurringExpectedAmount(
    val amount: Double,
    val confidence: String,
    val min: Double?,
    val max: Double?,
    val label: String,
)

fun CanonicalRecurringItem.canonicalExpectedAmount(): CanonicalRecurringExpectedAmount {
    require(amountMode == "fixed" || amountMode == "variable") {
        "Επίλεξε έγκυρο τύπο ποσού παγίου."
    }
    if (amountMode == "fixed") {
        require(!estimateMinPresent && !estimateMaxPresent) {
            "Το εύρος ποσού επιτρέπεται μόνο σε μεταβλητά πάγια."
        }
    } else {
        fun exactPositiveCents(value: Double?): Long? {
            if (value == null || !value.isFinite()) return null
            return runCatching { moneyToCents(value) }.getOrNull()
                ?.takeIf { it > 0L && kotlin.math.abs(value * 100.0 - it.toDouble()) < 1e-6 }
        }
        require(exactPositiveCents(amount) != null) {
            "Η εκτίμηση πρέπει να είναι θετικό ποσό με δύο δεκαδικά."
        }
        require(estimateMinPresent == estimateMaxPresent) {
            "Συμπλήρωσε και τα δύο άκρα του εύρους ή κανένα."
        }
        if (estimateMinPresent) {
            val low = exactPositiveCents(estimateMin)
            val high = exactPositiveCents(estimateMax)
            require(low != null && high != null && low <= exactPositiveCents(amount)!! &&
                exactPositiveCents(amount)!! <= high) {
                "Το εύρος πρέπει να περιλαμβάνει την εκτίμηση και να χρησιμοποιεί λεπτά ευρώ."
            }
        }
    }
    return CanonicalRecurringExpectedAmount(
        amount = centsToMoney(moneyToCents(amount)),
        confidence = if (amountMode == "variable") "estimated" else "fixed",
        min = if (amountMode == "variable") estimateMin else null,
        max = if (amountMode == "variable") estimateMax else null,
        label = if (amountMode == "variable") "Εκτίμηση · όχι πραγματική χρέωση" else "Σταθερό ποσό",
    )
}

internal fun JsonObject.toCanonicalRecurring(): CanonicalRecurringItem? {
    val id = string("id")?.takeIf(String::isNotBlank) ?: return null
    val rawInterval = number("recurrenceInterval")
    val interval = if (rawInterval != null && rawInterval in 1.0..120.0 &&
        rawInterval % 1.0 == 0.0) rawInterval.toInt() else 1
    return CanonicalRecurringItem(
        id = id,
        name = string("name") ?: id,
        amount = number("amount") ?: 0.0,
        accountId = string("accountId").orEmpty(),
        category = string("category").orEmpty(),
        note = string("note").orEmpty(),
        subcategory = string("subcategory"),
        active = bool("active") == true,
        status = string("status"),
        day = number("day")?.toInt(),
        firstExpectedDate = string("firstExpectedDate"),
        recurrenceUnit = string("recurrenceUnit"),
        recurrenceInterval = interval,
        logoAssetKey = string("logoAssetKey"),
        source = string("source"),
        endDate = string("endDate"),
        // Unlike an editor draft, an imported Web row must not be silently
        // rewritten from an unknown mode to fixed or lose invalid range bounds.
        amountMode = string("amountMode") ?: "fixed",
        estimateMin = number("estimateMin"),
        estimateMax = number("estimateMax"),
        estimateMinPresent = containsKey("estimateMin"),
        estimateMaxPresent = containsKey("estimateMax"),
        priceHistory = this["priceHistory"],
    )
}

/** Seed replacement by full canonical override, followed by custom recurring records. */
fun CanonicalFinanceDocument.allCanonicalRecurringItems(): List<CanonicalRecurringItem> {
    val overrides = state.obj("recurringOverrides")
    val seeded = seed.array("recurring").mapNotNull { raw ->
        val original = raw as? JsonObject ?: return@mapNotNull null
        val id = original.string("id") ?: return@mapNotNull null
        ((overrides[id] as? JsonObject) ?: original).toCanonicalRecurring()
    }
    return seeded + state.array("recurringCustom")
        .mapNotNull { (it as? JsonObject)?.toCanonicalRecurring() }
}

fun CanonicalFinanceDocument.activeCanonicalRecurringItems(): List<CanonicalRecurringItem> =
    allCanonicalRecurringItems().filter { it.effectiveStatus == "active" }

fun CanonicalFinanceDocument.canonicalRecurringMonthlyTotal(): Double =
    activeCanonicalRecurringItems().sumOf(CanonicalRecurringItem::monthlyEquivalent)

private fun LocalDate.addRecurringMonths(months: Int): LocalDate {
    val destination = YearMonth.from(this).plusMonths(months.toLong())
    return destination.atDay(min(dayOfMonth, destination.lengthOfMonth()))
}

private fun dateOnly(raw: String?): LocalDate? =
    raw?.takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Web recurringPayments: explicitly attributed expense payments, latest-first.
 * Invalid dates cannot enter canonical date calculations; retain all valid
 * payments and never rewrite or delete original historical event records.
 */
data class CanonicalRecurringPaymentHistory(
    val paymentCount: Int,
    val lastPaymentDateIso: String?,
)

fun CanonicalFinanceDocument.canonicalRecurringPaymentHistory(
    id: String, asOf: LocalDate? = null,
): CanonicalRecurringPaymentHistory {
    val dates = recurringPaymentDates(id, asOf)
    return CanonicalRecurringPaymentHistory(dates.size, dates.firstOrNull()?.toString())
}

/** Web recurringVariable.ts: only linked expenses represent actual payments.
 * Never present an estimate, a future event, or an unrelated kind as money paid.
 */
data class CanonicalRecurringActualPayment(
    val eventId: String,
    val dateIso: String,
    val amount: Double,
    /** Historical attribution is read-only and never a mutable canonical event. */
    val legacyTransactionId: String? = null,
    val cycleDueDateIso: String? = null,
    val cycleSettled: Boolean? = null,
)

data class CanonicalRecurringActualPayments(
    val count: Int,
    val totalAmount: Double,
    val lastPaymentDateIso: String?,
    val lastPaymentAmount: Double?,
    /** Read-only linked expense rows, newest first, sourced from the canonical ledger. */
    val records: List<CanonicalRecurringActualPayment> = emptyList(),
)

fun CanonicalFinanceDocument.canonicalRecurringActualPayments(
    recurringId: String,
    fromDateIso: String,
    throughDateIso: String,
): CanonicalRecurringActualPayments {
    require(fromDateIso <= throughDateIso) { "Μη έγκυρο διάστημα πληρωμών." }
    val payments = canonicalAttributedRecurringPayments(recurringId)
        .filter { it.date.toString() in fromDateIso..throughDateIso }
        // Preserve Web recurringVariable date/locale-ID ordering for actual amounts.
        .sortedWith(Comparator { left, right ->
            val byDate = left.date.compareTo(right.date)
            if (byDate != 0) byDate else Collator.getInstance(Locale.US).compare(left.id, right.id)
        })
    var totalCents = 0L
    payments.forEach { event ->
        val amount = event.amount
            ?: throw IllegalArgumentException("Μη έγκυρο πραγματικό ποσό πληρωμής.")
        totalCents = Math.addExact(totalCents, moneyToCents(amount))
        require(totalCents in -9_007_199_254_740_991L..9_007_199_254_740_991L) {
            "Μη έγκυρο πραγματικό ποσό πληρωμών."
        }
    }
    val last = payments.lastOrNull()
    return CanonicalRecurringActualPayments(
        count = payments.size,
        totalAmount = centsToMoney(totalCents),
        lastPaymentDateIso = last?.date?.toString(),
        lastPaymentAmount = last?.amount,
        records = payments.asReversed().map { event ->
            CanonicalRecurringActualPayment(
                eventId = event.id,
                dateIso = event.date.toString(),
                legacyTransactionId = event.legacyTransactionId,
                cycleDueDateIso = event.cycleDueDate?.toString(),
                cycleSettled = event.cycleSettled,
                amount = centsToMoney(moneyToCents(event.amount
                    ?: throw IllegalArgumentException("Μη έγκυρο πραγματικό ποσό πληρωμής."))),
            )
        },
    )
}

/**
 * Web recurringUpcoming sorts active entries by next due date and then by
 * localized name; inactive entries follow their historical stored order.
 * Return the original identity-bearing objects, including duplicate IDs:
 * display stays independent and existing mutation guards remain in effect.
 */
fun CanonicalFinanceDocument.canonicalWebRecurringManagementOrder(
    asOf: LocalDate,
): List<CanonicalRecurringItem> {
    val indexed = allCanonicalRecurringItems().withIndex().toList()
    val collator = Collator.getInstance(Locale.forLanguageTag("el-GR"))
    val active = indexed.filter { it.value.effectiveStatus == "active" }
        .map { indexedItem ->
            Triple(
                indexedItem,
                nextCanonicalRecurringDate(indexedItem.value, asOf)?.toString() ?: "9999",
                indexedItem.value.name,
            )
        }
        .sortedWith(Comparator { a, b ->
            val due = a.second.compareTo(b.second)
            if (due != 0) due
            else {
                val name = collator.compare(a.third, b.third)
                if (name != 0) name else a.first.index.compareTo(b.first.index)
            }
        })
        .map { it.first.value }
    val inactive = indexed.filter { it.value.effectiveStatus != "active" }.map { it.value }
    return active + inactive
}

internal fun CanonicalFinanceDocument.recurringPaymentDates(
    id: String, asOf: LocalDate? = null,
): List<LocalDate> = canonicalAttributedRecurringPayments(id, asOf).map { it.date }

/** Web typicalPaymentDay uses recorded payment day(s) before first anchor/day. */
fun CanonicalFinanceDocument.canonicalTypicalRecurringPaymentDay(
    item: CanonicalRecurringItem, asOf: LocalDate? = null,
): Int? {
    val payments = canonicalAttributedRecurringPayments(item.id, asOf)
        .mapNotNull { it.effectiveCycleDate }
    if (payments.isNotEmpty()) {
        return (payments.sumOf { it.dayOfMonth }.toDouble() / payments.size)
            .roundToInt().coerceIn(1,31)
    }
    // Web recurring.ts: a nonempty firstExpectedDate is authoritative for the
    // typical day, even when it is malformed. Don't silently switch to day.
    val first = item.firstExpectedDate
    return if (!first.isNullOrEmpty()) {
        first.drop(8).take(2).toIntOrNull()?.takeIf { it != 0 }
    } else item.day
}

/** Current-month linked payment advances billing, and month/year intervals clamp short months. */
fun CanonicalFinanceDocument.nextCanonicalRecurringDate(
    item: CanonicalRecurringItem,
    asOf: LocalDate,
): LocalDate? {
    if (item.effectiveStatus != "active") return null
    if (hasExpandedRecurringProjection(item)) return expandedRecurringCycles(item, asOf).next
    val first = dateOnly(item.firstExpectedDate)
    val payments = recurringPaymentDates(item.id, asOf)
    if (item.recurrenceMonths == 1) {
        val paidThisMonth = payments.any { YearMonth.from(it) == YearMonth.from(asOf) }
        if (first != null && first.isAfter(asOf) &&
            !(paidThisMonth && YearMonth.from(first) == YearMonth.from(asOf))) return first
        val day = canonicalTypicalRecurringPaymentDay(item, asOf)
        // Web recurring.ts uses buildDate(Math.min(day, lastDay)): imported
        // days 32+ intentionally settle on month-end, not disappear from plans.
        if (day == null || day < 1) return first
        var month = YearMonth.from(asOf)
        var next = month.atDay(min(day,month.lengthOfMonth()))
        if (next.isBefore(asOf) || paidThisMonth) {
            month = month.plusMonths(1)
            next = month.atDay(min(day,month.lengthOfMonth()))
        }
        return next
    }
    var next = first ?: payments.firstOrNull()?.addRecurringMonths(item.recurrenceMonths) ?: return null
    var previous: LocalDate? = null
    var cycleStart = if (first == null) payments.firstOrNull() else null
    var count = 0
    while (!next.isAfter(asOf) && count++ < 240) {
        cycleStart = previous ?: cycleStart
        previous = next
        val later = next.addRecurringMonths(item.recurrenceMonths)
        if (!later.isAfter(next)) return null
        next = later
    }
    if (!next.isAfter(asOf)) return null
    val nextMonth = YearMonth.from(next)
    val nextPaid = payments.any { YearMonth.from(it) == nextMonth }
    val startMonth = cycleStart?.let(YearMonth::from)
    val previousPaid = previous != null && payments.any {
        val month = YearMonth.from(it)
        month < nextMonth && (startMonth == null || month > startMonth)
    }
    val upcoming = if (nextPaid) next.addRecurringMonths(item.recurrenceMonths) else next
    return if (previous == asOf && !previousPaid) previous else upcoming
}

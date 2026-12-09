package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.json.JsonObject

/** Read-only Web forecast.ts finance projection, not a second state store. */
data class CanonicalForecastMovement(
    val id: String, val date: LocalDate, val source: String,
    val label: String, val legs: List<CanonicalLedgerLeg>, val portfolioDelta: Double,
    val originalDueDate: LocalDate? = null,
)
data class CanonicalForecastPoint(val date: LocalDate, val portfolio: Double, val balances: Map<String, Double>)
data class CanonicalForecastAccount(
    val accountId: String, val current: Double, val projected: Double,
    val minimum: Double, val firstLowDate: LocalDate?, val firstNegativeDate: LocalDate?,
)
data class CanonicalCashFlowForecast(
    val asOf: LocalDate, val endDate: LocalDate, val horizonDays: Int,
    val currentPortfolio: Double, val projectedPortfolio: Double,
    val minimumPortfolio: Double, val minimumPortfolioDate: LocalDate,
    val points: List<CanonicalForecastPoint>, val movements: List<CanonicalForecastMovement>,
    val accounts: List<CanonicalForecastAccount>, val omitted: List<String>,
    val sourceCounts: Map<String, Int>,
) {
    val insufficientData: Boolean get() = movements.isEmpty()
}

private fun forecastDate(raw: String?): LocalDate? = runCatching { LocalDate.parse(raw) }.getOrNull()
private fun LocalDate.afterMonths(count: Int): LocalDate {
    val target = YearMonth.from(this).plusMonths(count.toLong())
    return target.atDay(min(dayOfMonth, target.lengthOfMonth()))
}
private fun LocalDate.atForecastDay(day: Int) =
    YearMonth.from(this).atDay(min(day, YearMonth.from(this).lengthOfMonth()))

/** Preserve Web's original loan payment day after February/month-end clamping. */
private fun LocalDate.followingForecastMonthAt(day: Int): LocalDate {
    val following = YearMonth.from(this).plusMonths(1)
    return following.atDay(min(day, following.lengthOfMonth()))
}

/**
 * The portfolio includes every non-credit account (including excluded savings); two valid
 * portfolio legs of a transfer net to zero. Omitted unsafe references are surfaced, not guessed.
 */
fun CanonicalFinanceDocument.cashFlowForecast(asOf: LocalDate, horizonDays: Int): CanonicalCashFlowForecast {
    require(horizonDays in setOf(30, 60, 90)) { "Ο ορίζοντας πρέπει να είναι 30, 60 ή 90 ημέρες." }
    val end = asOf.plusDays(horizonDays.toLong())
    val accounts = canonicalAccounts().filter { it.kind != "credit" }
    val ids = accounts.mapTo(mutableSetOf(), CanonicalAccount::id)
    val actual = accountBalances(asOf.toString())
    val balances = accounts.associate { it.id to (actual[it.id] ?: 0.0) }.toMutableMap()
    val start = balances.values.sum()
    val rows = mutableListOf<CanonicalForecastMovement>()
    val omitted = mutableListOf<String>()
    fun leg(id: String, amount: Double) = CanonicalLedgerLeg(id, amount)
    fun add(id: String, date: LocalDate, source: String, label: String, legs: List<CanonicalLedgerLeg>,
            originalDueDate: LocalDate? = null) {
        // Never allow invalid imported legs or overflow from otherwise finite
        // source money to poison all 30/60/90-day portfolio projections.
        val portfolioDelta = legs.filter { it.accountId in ids }
            .sumOf(CanonicalLedgerLeg::amount)
        if (legs.any { !it.amount.isFinite() } || !portfolioDelta.isFinite()) {
            omitted += "Η κίνηση πρόβλεψης «$label» δεν προβλήθηκε επειδή το ποσό της δεν είναι έγκυρο."
            return
        }
        rows += CanonicalForecastMovement(id, date, source, label, legs, portfolioDelta, originalDueDate)
    }
    // Match Web forecast omitted reasons: explain the affected named record,
    // never expose opaque canonical IDs as user-facing forecast diagnostics.
    // Web pendingScheduled orders dueDate/createdAt before collecting omission
    // warnings. Preserve stable physical order when both keys are identical.
    canonicalScheduled().filter { it.status == "pending" }
        .sortedWith(compareBy<CanonicalScheduledItem> { it.dueDate }.thenBy { it.createdAt })
        .forEach { scheduled ->
        val due = forecastDate(scheduled.dueDate) ?: run {
            omitted += "Η προγραμματισμένη κίνηση «${scheduled.note}» δεν προβλήθηκε επειδή η ημερομηνία της δεν είναι έγκυρη."
            return@forEach
        }
        if (due.isAfter(end)) return@forEach
        if (!scheduled.amount.isFinite()) {
            omitted += "Η προγραμματισμένη κίνηση «${scheduled.note}» δεν προβλήθηκε επειδή το ποσό της δεν είναι έγκυρο."
            return@forEach
        }
        val date = if (due.isBefore(asOf)) asOf else due
        if (scheduled.kind == "transfer") {
            val from = scheduled.fromAccountId
            val to = scheduled.toAccountId
            if (from !in ids || to !in ids || from == to) {
                omitted += "Η προγραμματισμένη μεταφορά «${scheduled.note}» δεν προβλήθηκε επειδή οι λογαριασμοί της δεν είναι πλέον έγκυροι."
                return@forEach
            }
            add("forecast-scheduled-${scheduled.id}", date, "scheduled", scheduled.note,
                listOf(leg(from!!, -abs(scheduled.amount)), leg(to!!, abs(scheduled.amount))))
        } else {
            val id = scheduled.accountId
            if (id !in ids) {
                omitted += "Η προγραμματισμένη κίνηση «${scheduled.note}» δεν προβλήθηκε επειδή ο λογαριασμός της δεν είναι διαθέσιμος."
                return@forEach
            }
            add("forecast-scheduled-${scheduled.id}", date, "scheduled", scheduled.note,
                listOf(leg(id!!, if (scheduled.kind == "income") abs(scheduled.amount) else -abs(scheduled.amount))))
        }
    }
    activeCanonicalRecurringItems().forEach { item ->
        if (item.accountId !in ids) {
            omitted += "Το πάγιο «${item.name}» δεν προβλήθηκε επειδή ο λογαριασμός του δεν είναι διαθέσιμος."
            return@forEach
        }
        if (hasExpandedRecurringProjection(item)) {
            val cycles = expandedRecurringCycles(item, asOf)
            if (cycles.next == null) omitted += "Δεν υπάρχει αρκετή πληροφορία επόμενης ημερομηνίας για το πάγιο «${item.name}»."
            for (due in cycles.forecastDates(item, end)) {
                val remaining = recurringCycleRemaining(item, due, end)
                if (remaining == null) {
                    omitted += "Άγνωστο υπολειπόμενο ποσό: ${item.name} · $due"
                    continue
                }
                if (remaining <= 0.0) continue
                val overdue = due.isBefore(asOf)
                val estimate = item.canonicalRecurringPriceAt(due)?.confidence == "estimated"
                val label = when {
                    overdue -> "Ληξιπρόθεσμο: ${item.name}" + if (estimate) " (εκτίμηση)" else ""
                    estimate -> "Εκτίμηση: ${item.name}"
                    else -> item.name
                }
                add("forecast-recurring-${item.id}-$due", maxOf(due, asOf), "recurring", label,
                    listOf(leg(item.accountId, -remaining)), due.takeIf { overdue })
            }
            return@forEach
        }
        if (!item.amount.isFinite()) {
            omitted += "Το πάγιο «${item.name}» δεν προβλήθηκε επειδή η εκτίμηση ποσού δεν είναι έγκυρη."
            return@forEach
        }
        var next = nextCanonicalRecurringDate(item, asOf)
        if (next == null) {
            omitted += "Το πάγιο «${item.name}» δεν προβλήθηκε επειδή δεν υπάρχει αρκετή πληροφορία ημερομηνίας."
            return@forEach
        }
        var guard = 0
        while (next != null && !next.isAfter(end) && guard <= 120) {
            add("forecast-recurring-${item.id}-$next", next, "recurring",
                if (item.isVariableEstimate) "Εκτίμηση: ${item.name}" else item.name,
                listOf(leg(item.accountId, -abs(item.amount))))
            val following = next.afterMonths(item.recurrenceMonths)
            if (!following.isAfter(next)) break
            next = following
            guard++
        }
    }
    // Use the same Web loans.ts as-of projections as the Money/Loans screen,
    // instead of independently parsing billing-day strings and debt baselines.
    // Web forecast.ts iterates each loan row, including historic repeated IDs.
    // A map by ID wrongly assigns the last duplicate's remaining installments
    // to every row (or suppresses an unpaid row entirely).
    val loanBalances = canonicalLoanBalanceRows(asOf.toString())
    val horizonLoanBalances = canonicalLoanBalanceRows(end.toString())
    val overrideLoans = state.obj("loanOverrides")
    val loans = seed.array("loans").mapNotNull { it as? JsonObject }
        .map { (overrideLoans[it.string("id").orEmpty()] as? JsonObject) ?: it } +
        state.array("customLoans").mapNotNull { it as? JsonObject }
    loans.forEachIndexed { rowIndex, loan ->
        val loanId = loan.string("id") ?: return@forEachIndexed
        val name = loan.string("name").orEmpty()
        val totalInstallments = (loan.number("installments") ?: 0.0).toInt().coerceAtLeast(0)
        // Web forecast.ts skips non-positive nominal installments; abs() here would
        // incorrectly invent a future debit for a negative legacy installment.
        val installment = loan.number("installment") ?: 0.0
        // Preserve source row identity, including historical duplicate IDs.
        val balance = loanBalances.getOrNull(rowIndex) ?: return@forEachIndexed
        val self = balance.isSelfLoan
        val external = balance.isLiabilityRepayment && !self
        val horizonBalance = if (external) horizonLoanBalances.getOrNull(rowIndex) ?: return@forEachIndexed else balance
        val left = horizonBalance.remainingInstallments
        var gross = if (external) runCatching { moneyToCents(horizonBalance.remaining) }.getOrNull() ?: run {
            omitted += "Η υποχρέωση «$name» δεν προβλήθηκε επειδή το ποσό της δεν είναι έγκυρο."
            return@forEachIndexed
        } else Long.MAX_VALUE
        if (external && (left <= 0 || gross <= 0)) {
            if ((left > 0) != (gross > 0) || horizonBalance.paidAmount >
                (loan.number("total") ?: 0.0) - (loan.number("forgivenAmount") ?: 0.0) + .005)
                omitted += "Η υποχρέωση «$name» έχει ασυμφωνία υπολειπόμενων δόσεων και συνολικού ποσού. Χρειάζεται επιβεβαίωση στοιχείων."
            return@forEachIndexed
        }
        if (totalInstallments == 0 || left <= 0 || !installment.isFinite() || installment <= 0.0) return@forEachIndexed
        if (self) {
            omitted += "Το εσωτερικό δάνειο «$name» δεν προβλήθηκε επειδή δεν υπάρχει ρητός λογαριασμός προορισμού για ουδέτερη εσωτερική μεταφορά."
            return@forEachIndexed
        }
        // Web uses loan.defaultAccountId || settings.defaultLoanAccount, so an
        // explicitly empty legacy ID still resolves through the configured default.
        val accountId = loan.string("defaultAccountId")?.takeIf(String::isNotEmpty)
            ?: state.obj("settings").string("defaultLoanAccount")
        if (accountId !in ids) {
            omitted += "Η δόση «$name» δεν προβλήθηκε επειδή ο λογαριασμός πληρωμής δεν είναι διαθέσιμος."
            return@forEachIndexed
        }
        // Zero-installment fees do not settle a monthly cycle. For external
        // obligations reserve all future booked cash/counts through the horizon.
        val payments = state.array("events").filterIsInstance<JsonObject>().filter {
            it.string("loanId") == loanId && it.canonicalLoanInstallmentCount() > 0
        }
        val knownDates = payments.mapNotNull { forecastDate(it.string("date")) }.filter { !it.isAfter(asOf) }
        val bookedMonths = if (external) payments.mapNotNull { forecastDate(it.string("date")) }
            .filter { !it.isAfter(end) }.map { YearMonth.from(it) }.toSet() else emptySet()
        val typical = balance.typicalPaymentDay
        if (typical == null) {
            omitted += "Η δόση «$name» δεν προβλήθηκε επειδή δεν υπάρχει γνωστή ημέρα πληρωμής."
            return@forEachIndexed
        }
        val anchor = forecastDate(loan.string("firstExpectedDate"))
        var next = if (anchor != null && !anchor.isBefore(asOf)) anchor else
            asOf.atForecastDay(typical).let { if (it.isBefore(asOf)) it.afterMonths(1) else it }
        if (YearMonth.from(next) == YearMonth.from(asOf) &&
            knownDates.any { YearMonth.from(it) == YearMonth.from(asOf) }) next = next.followingForecastMonthAt(typical)
        var count = 0
        while (!next.isAfter(end) && count < left && gross > 0) {
            if (YearMonth.from(next) in bookedMonths) {
                next = next.followingForecastMonthAt(typical)
                continue
            }
            val amount = if (external) {
                val nominal = runCatching { moneyToCents(installment) }.getOrNull() ?: break
                centsToMoney(minOf(gross, nominal))
            } else installment
            if (amount <= 0) break
            add("forecast-loan-$loanId-$next-$count", next, "loan", name,
                listOf(leg(accountId!!, -amount)))
            if (external) gross -= moneyToCents(amount)
            next = next.followingForecastMonthAt(typical)
            count++
        }
        if (external && ((gross <= 0 && count < left) || (count == left && gross > 0)))
            omitted += "Η πλήρης κάλυψη των δόσεων «$name» δεν συμφωνεί με το υπολειπόμενο συνολικό ποσό. Δεν εκτιμήθηκαν πρόσθετες δόσεις ή τόκοι."
    }
    canonicalEvents().forEach { event ->
        val date = forecastDate(event.date) ?: return@forEach
        if (!date.isAfter(asOf) || date.isAfter(end)) return@forEach
        val legs = event.legs.filter { it.accountId in ids }
        if (legs.isNotEmpty()) add("forecast-event-${event.id}", date, "dated_event", event.note, legs)
    }
    // Web forecast.ts uses localeCompare for same-day source and ID ties.
    // Unicode compareTo would put imported uppercase IDs before lowercase.
    val webTextOrder = java.text.Collator.getInstance(java.util.Locale.US)
    rows.sortWith(Comparator { left, right ->
        val dateOrder = left.date.compareTo(right.date)
        if (dateOrder != 0) dateOrder else {
            val sourceOrder = webTextOrder.compare(left.source, right.source)
            if (sourceOrder != 0) sourceOrder else webTextOrder.compare(left.id, right.id)
        }
    })
    val initial = balances.toMap()
    val minimum = balances.toMutableMap()
    val low = balances.mapValues { if (it.value < 100.0) asOf else null }.toMutableMap()
    val negative = balances.mapValues { if (it.value < 0.0) asOf else null }.toMutableMap()
    var portfolio = start
    var portfolioMin = start
    var portfolioMinDate = asOf
    val points = mutableListOf(CanonicalForecastPoint(asOf, portfolio, balances.toMap()))
    // Even individually finite finance movements can overflow when combined.
    // Stage each movement atomically: do not poison another source or account.
    val acceptedRows = mutableListOf<CanonicalForecastMovement>()
    rows.groupBy(CanonicalForecastMovement::date).forEach { (date, daily) ->
        var appliedToday = false
        daily.forEach { item ->
            val tentative = balances.toMutableMap()
            val safe = item.legs.all { movementLeg ->
                if (movementLeg.accountId !in ids) true else {
                    val nextBalance = (tentative[movementLeg.accountId] ?: 0.0) + movementLeg.amount
                    if (!nextBalance.isFinite()) false else {
                        tentative[movementLeg.accountId] = nextBalance
                        true
                    }
                }
            } && tentative.values.sum().isFinite()
            if (!safe) {
                omitted += "Η κίνηση πρόβλεψης «${item.label}» δεν προβλήθηκε επειδή θα δημιουργούσε μη έγκυρο υπόλοιπο."
            } else {
                balances.putAll(tentative)
                acceptedRows += item
                appliedToday = true
            }
        }
        if (!appliedToday) return@forEach
        portfolio = balances.values.sum()
        if (portfolio < portfolioMin) { portfolioMin = portfolio; portfolioMinDate = date }
        accounts.forEach { account ->
            val id = account.id
            val value = balances[id] ?: 0.0
            minimum[id] = min(minimum[id] ?: value, value)
            if (low[id] == null && value < 100.0) low[id] = date
            if (negative[id] == null && value < 0.0) negative[id] = date
        }
        val current = CanonicalForecastPoint(date, portfolio, balances.toMap())
        if (points.last().date == date) points[points.lastIndex] = current else points += current
    }
    if (points.last().date != end) points += CanonicalForecastPoint(end, portfolio, balances.toMap())
    return CanonicalCashFlowForecast(
        asOf, end, horizonDays, start, portfolio, portfolioMin, portfolioMinDate, points, acceptedRows,
        accounts.map { account ->
            CanonicalForecastAccount(account.id, initial[account.id] ?: 0.0,
                balances[account.id] ?: 0.0, minimum[account.id] ?: 0.0,
                low[account.id], negative[account.id])
        }, omitted, listOf("scheduled", "recurring", "loan", "dated_event")
            .associateWith { source -> acceptedRows.count { it.source == source } },
    )
}

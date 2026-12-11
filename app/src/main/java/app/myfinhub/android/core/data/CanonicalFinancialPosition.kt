package app.myfinhub.android.core.data

import java.time.LocalDate

/** Date-scoped Web v1.7.6 financialPosition. No new ledger events or storage. */
data class CanonicalFinancialPositionAmounts(
    val available: Double,
    val cashAssets: Double,
    val receivables: Double,
    val assets: Double,
    val creditDebt: Double,
    val negativeBalances: Double,
    val externalPrincipal: Double,
    val knownLiabilities: Double,
    val knownSubtotal: Double,
)

data class CanonicalFinancialPosition(
    val asOf: String,
    val amounts: CanonicalFinancialPositionAmounts?,
    val unknownLoanIds: List<String> = emptyList(),
    val uncertainCredit: Boolean = false,
) {
    val complete: Boolean get() = amounts != null && unknownLoanIds.isEmpty() && !uncertainCredit
    val netWorth: Double? get() = amounts?.knownSubtotal?.takeIf { complete }
}

/**
 * Partition real credit ledger legs, including archived/deleted ownership,
 * instead of adding card projections to the aggregate liability. Positive
 * credit on one card cannot offset debt on another. Missing principal is
 * unknown, not zero or the gross installment schedule.
 */
fun CanonicalFinanceDocument.canonicalFinancialPosition(
    asOf: String,
    balances: Map<String, Double> = accountBalances(asOf),
): CanonicalFinancialPosition = try {
    require(LocalDate.parse(asOf).toString() == asOf)
    val accounts = canonicalAccounts()
    require(accounts.map { it.id }.distinct().size == accounts.size)
    require(accounts.none { it.id == CREDIT_ACCOUNT_ID && it.kind != "credit" })
    fun checked(value: Long): Long {
        require(value in -9_007_199_254_740_991L..9_007_199_254_740_991L)
        return value
    }
    fun plus(a: Long, b: Long) = checked(Math.addExact(a, b))
    fun cents(value: Double) = checked(moneyToCents(value))
    val residual = linkedMapOf<String, Long>()
    var cashAssets = 0L
    var negativeBalances = 0L
    for (account in accounts) {
        val value = cents(balances[account.id] ?: 0.0)
        if (account.kind == "credit") residual[account.id] = value
        else if (value >= 0L) cashAssets = plus(cashAssets, value)
        else negativeBalances = plus(negativeBalances, -value)
    }
    // Web allAccounts adds the synthetic credit account when it is absent
    // from imported seed definitions. Android accountBalances already has it.
    if (CREDIT_ACCOUNT_ID !in residual) residual[CREDIT_ACCOUNT_ID] =
        cents(balances[CREDIT_ACCOUNT_ID] ?: 0.0)
    val cardIds = (canonicalCards().filter { it.kind == "credit" }.map { it.id } +
        deletedCreditCardReferences().map { it.id }).distinct()
    val legacyOwner = legacyCreditOwnerId()
    val signedByCard = mutableMapOf<String, Long>()
    var uncertainCredit = false
    val assignedIds = mutableSetOf<String>()
    for (event in canonicalEvents()) {
        if (event.date > asOf) continue
        if (event.kind !in setOf("card_purchase", "card_payment") &&
            !(event.kind == "expense" && event.funding.any { it.kind == "credit" })) continue
        val owner = event.cardId?.takeIf { it.isNotEmpty() } ?: legacyOwner
        if (owner !in cardIds || owner == null) continue
        if (!assignedIds.add(event.id)) {
            // Web's ownership dedup leaves the duplicate in residual credit.
            // Do not certify a complete position for ambiguous imported IDs.
            uncertainCredit = true
            continue
        }
        for (leg in event.legs) {
            val current = residual[leg.accountId] ?: continue
            val value = cents(leg.amount)
            signedByCard[owner] = plus(signedByCard[owner] ?: 0L, value)
            residual[leg.accountId] = plus(current, -value)
        }
    }
    var creditDebt = 0L
    for (signed in signedByCard.values + residual.values) {
        creditDebt = plus(creditDebt, maxOf(0L, -signed))
        if (signed > 0L) uncertainCredit = true
    }
    val receivables = cents(receivableOutstanding(asOf))
    val unknownLoans = mutableListOf<String>()
    var externalPrincipal = 0L
    for (loan in canonicalLoanBalanceRows(asOf)) {
        if (loan.isSelfLoan) continue
        if (loan.isLiabilityRepayment) {
            val evidence = loan.principal
            if (evidence is CanonicalLoanPrincipalProjection.Known)
                externalPrincipal = plus(externalPrincipal, cents(evidence.principal))
            else unknownLoans += loan.id
        } else if (!loan.remaining.isFinite() || loan.remaining > 0.005) unknownLoans += loan.id
    }
    val available = cents(accounts.filter { it.kind != "credit" && !it.excludeFromAvailable }
        .sumOf { balances[it.id] ?: 0.0 })
    val assets = plus(cashAssets, receivables)
    val liabilities = plus(plus(negativeBalances, creditDebt), externalPrincipal)
    val subtotal = plus(assets, -liabilities)
    CanonicalFinancialPosition(asOf, CanonicalFinancialPositionAmounts(
        centsToMoney(available), centsToMoney(cashAssets), centsToMoney(receivables),
        centsToMoney(assets), centsToMoney(creditDebt), centsToMoney(negativeBalances),
        centsToMoney(externalPrincipal), centsToMoney(liabilities), centsToMoney(subtotal),
    ), unknownLoans, uncertainCredit)
} catch (_: IllegalArgumentException) {
    // Invalid imported monetary data is not a zero balance.
    CanonicalFinancialPosition(asOf, null)
} catch (_: ArithmeticException) {
    CanonicalFinancialPosition(asOf, null)
} catch (_: java.time.DateTimeException) {
    CanonicalFinancialPosition(asOf, null)
}

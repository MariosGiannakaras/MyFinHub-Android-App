package app.myfinhub.android.core.data

import java.math.BigDecimal
import java.math.RoundingMode

/** Explicit EUR input, not an imported historical value: no exponent, grouping or rounding. */
internal fun parseExactMoneyInputCents(text: String): Long? = runCatching {
    val normalized = text.trim().replace(',', '.')
    if (!normalized.matches(Regex("""-?\d+(\.\d{1,2})?"""))) return null
    val cents = BigDecimal(normalized).setScale(2, RoundingMode.UNNECESSARY)
        .movePointRight(2).longValueExact()
    if (cents !in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS ||
        moneyToCents(centsToMoney(cents)) != cents) return null
    cents
}.getOrNull()

internal fun exactPositiveMoneyCents(amount: Double): Long {
    val cents = moneyToCents(amount)
    require(cents > 0 && kotlin.math.abs(amount * 100.0 - cents.toDouble()) <= 1e-6) {
        "Το ποσό πρέπει να είναι θετικό και να έχει έως δύο δεκαδικά."
    }
    return cents
}

package app.myfinhub.android.core.data

import java.math.BigDecimal
import java.math.RoundingMode

/** Exact decimal input, without rounding, grouping, exponents or non-finite values. */
internal fun String.parseCanonicalCurrencyCents(): Long? = runCatching {
    val normalized = trim().replace(',', '.')
    if (!normalized.matches(Regex("""-?\d+(\.\d{1,2})?"""))) return null
    BigDecimal(normalized)
        .setScale(2, RoundingMode.UNNECESSARY)
        .movePointRight(2)
        .longValueExact().takeIf { it in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS &&
            moneyToCents(it / 100.0) == it }
}.getOrNull()


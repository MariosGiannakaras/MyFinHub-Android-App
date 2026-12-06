package app.myfinhub.android.feature.quickentry

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** Web domain.ts suggestSplitParts parsing, without generated/random transaction IDs. */
data class WebSplitSuggestion(
    val label: String,
    val category: String,
    val amountText: String,
    val kind: String,
)

private val webSplitMoneyTokens = Regex("""(\d{1,5}(?:[.,]\d{1,2})?)\s*€""")
private val webSplitTrailingAmounts = Regex("""\s*[:=]?\s*\d[\d.,]*(?:\s*€)?[\s\S]*$""")

fun canonicalWebSplitSuggestions(
    note: String,
    fallbackCategory: String = "Άλλο",
): List<WebSplitSuggestion> = note.trim().split('\n').mapNotNull { raw ->
    val line=raw.trim()
    if (line.isEmpty()) return@mapNotNull null
    val amountTokens=webSplitMoneyTokens.findAll(line)
        .mapNotNull { hit -> hit.groupValues[1].replace(',','.').toDoubleOrNull() }
        .filter { it > 0.0 && it.isFinite() }.toList()
    if (amountTokens.isEmpty()) return@mapNotNull null
    val amount=amountTokens.sum()
    val kind=with(line.uppercase(Locale.forLanguageTag("el-GR"))) {
        when {
            contains("ΕΠΙΣΤΡΟΦ") -> "refund"
            contains("ΜΙΣΘ") || contains("ΕΠΙΔΟΜ") || contains("ΔΩΡΟ") -> "income"
            contains("ΑΠΟΤΑΜΙΕΥΣ") || contains("PAY&SAVE") -> "saving"
            contains("ΔΙΟΡΘΩΣ") || contains("ΔΙΌΡΘΩΣ") -> "reconciliation"
            contains("ΜΕΤΑΦΟΡ") || contains("ΑΝΑΛΗΨ") -> "transfer"
            else -> "expense"
        }
    }
    val stripped=line.replace(webSplitTrailingAmounts,"").trim()
    WebSplitSuggestion(
        label=stripped.ifBlank { line.take(40) },
        category=fallbackCategory,
        amountText=BigDecimal.valueOf(amount).setScale(2,RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString(),
        kind=kind,
    )
}

/**
 * Without a separately declared total, reject ambiguous/malformed euro tokens before the
 * Web-compatible suggestion parser can read a trailing substring (e.g. 345 from 12.345 €).
 * Non-money prose is harmless; every explicit euro token must be recognized in full.
 */
private fun String.hasOnlyUnambiguousEuroTokens(): Boolean = lineSequence().all { line ->
    val matches = webSplitMoneyTokens.findAll(line).toList()
    matches.size == line.count { it == '€' } && matches.all { match ->
        val prefix = line.substring(0, match.range.first)
        val preceding = prefix.lastOrNull()
        val previousNonWhitespace = prefix.trimEnd().lastOrNull()
        (preceding == null || (!preceding.isLetterOrDigit() && preceding !in ".,+-_'’")) &&
            (previousNonWhitespace == null || (!previousNonWhitespace.isDigit() && previousNonWhitespace != '-')) &&
            match.groupValues[1].toCurrencyCentsOrNull()?.let { it > 0L } == true
    }
}

/**
 * The Android split writer currently represents expense parts only.
 * Web's other predicted semantics MUST NOT be silently downcast to expense.
 * Suggestions are opt-in, cannot replace user-edited parts, and are applied
 * only when all expense lines form an exact, safely representable total.
 */
fun QuickEntryUiState.safeWebExpenseSplitSuggestions(): List<QuickEntrySplitPartDraft> {
    if (kind != QuickEntryKind.SPLIT ||
        splitParts.any {
            it.amountText.isNotBlank() || it.label.isNotBlank() ||
                it.subcategory.isNotBlank() || it.category != category
        }
    ) return emptyList()
    if (expenseCategories.none { it.name == category } || !note.hasOnlyUnambiguousEuroTokens()) return emptyList()
    val suggestions=canonicalWebSplitSuggestions(note,category)
    if (suggestions.size !in 2..12 || suggestions.any { it.kind != "expense" }) return emptyList()
    if (suggestions.map { it.amountText }.positiveSplitTotalCentsOrNull() == null) return emptyList()
    return suggestions.mapIndexed { index, row ->
        QuickEntrySplitPartDraft(
            id="part-" + (index + 1),
            label=row.label,
            category=row.category,
            amountText=row.amountText,
        )
    }
}

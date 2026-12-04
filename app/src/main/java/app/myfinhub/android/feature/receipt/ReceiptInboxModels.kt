package app.myfinhub.android.feature.receipt

import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.feature.activity.ActivityItem
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Only explicitly reviewed fields. No image, URI, QR payload, raw OCR or SMS. */
@Serializable
internal data class ReceiptInboxDraft(
    val id: String,
    val cents: Long,
    val date: String,
    val merchant: String,
    val lines: List<ReceiptInboxLine> = emptyList(),
    val association: ReceiptPurchaseAnchor? = null,
) {
    fun valid(): Boolean = runCatching {
        UUID.fromString(id).toString() == id && cents in 1..99_999_999 &&
            receiptInboxDate(date) && merchant.length <= 90 && merchant == merchant.trim() &&
            (lines.isEmpty() || (lines.size in 2..12 &&
                lines.all { it.label.isNotBlank() && it.label.length <= 220 && it.cents in 1..99_999_999 } &&
                lines.sumOf { it.cents } == cents)) &&
            (association == null || association.valid() && matches(association))
    }.getOrDefault(false)

    fun matches(anchor: ReceiptPurchaseAnchor): Boolean = anchor.cents == cents &&
        abs(ChronoUnit.DAYS.between(LocalDate.parse(date), LocalDate.parse(anchor.date))) <= 3

    companion object {
        fun fromReviewed(prefill: ReceiptPrefill): ReceiptInboxDraft {
            require(prefill.bankAlertKind == null && prefill.bankSmsInboxId == null && prefill.bankAlertCardLastFour == null)
            return ReceiptInboxDraft(
                UUID.randomUUID().toString(), requireNotNull(receiptReviewedCents(prefill.amountText)),
                prefill.dateText, prefill.merchant.trim(),
                prefill.splitLines.map { ReceiptInboxLine(it.label.trim(), requireNotNull(receiptReviewedCents(it.amountText))) },
            ).also { require(it.valid()) }
        }
    }
}

@Serializable
internal data class ReceiptInboxLine(val label: String, val cents: Long)

private fun receiptInboxDate(value: String): Boolean =
    runCatching { LocalDate.parse(value).let { it.toString() == value && it.year in 2000..2100 } }.getOrDefault(false)

private val purchaseKinds = setOf("expense", "split", "card_purchase")

/** Local reference to one current, committed purchase; never a finance mutation. */
@Serializable
internal data class ReceiptPurchaseAnchor(
    val sourceId: String,
    val legacy: Boolean,
    val kind: String,
    val date: String,
    val cents: Long,
) {
    fun valid(): Boolean = sourceId.isNotBlank() && sourceId == sourceId.trim() &&
        sourceId.length <= 500 && kind in purchaseKinds && receiptInboxDate(date) && cents in 1..99_999_999
}

internal fun receiptPurchaseAnchor(items: List<ActivityItem>, sourceId: String): ReceiptPurchaseAnchor? {
    val item = items.filter { it.id == sourceId }.singleOrNull() ?: return null
    if (item.pendingSync || item.pendingLabel != null || item.linkedFeeGroup != null || item.linkedFeeInvalid ||
        item.linkedLoanPayment || item.canonicalKind !in purchaseKinds ||
        (item.financeExpenseContribution ?: 0.0) <= 0.0) return null
    val cents = exactCanonicalMoneyCentsOrNull(abs(item.amount)) ?: return null
    return ReceiptPurchaseAnchor(item.id, item.isLegacyTransaction, item.canonicalKind, item.rawDate, cents)
        .takeIf { it.valid() }
}

internal fun receiptAssociationCandidates(draft: ReceiptInboxDraft, items: List<ActivityItem>): List<Pair<ReceiptPurchaseAnchor, ActivityItem>> {
    val counts = items.groupingBy { it.id }.eachCount()
    return items.asSequence().filter { counts[it.id] == 1 }.mapNotNull { item ->
        val anchor = receiptPurchaseAnchor(listOf(item), item.id) ?: return@mapNotNull null
        if (!draft.matches(anchor)) null else anchor to item
    }.sortedWith(compareBy<Pair<ReceiptPurchaseAnchor, ActivityItem>> {
        abs(ChronoUnit.DAYS.between(LocalDate.parse(draft.date), LocalDate.parse(it.first.date)))
    }.thenBy { it.first.sourceId }).toList()
}

internal fun receiptAssociationMatches(anchor: ReceiptPurchaseAnchor, items: List<ActivityItem>): Boolean =
    receiptPurchaseAnchor(items, anchor.sourceId) == anchor

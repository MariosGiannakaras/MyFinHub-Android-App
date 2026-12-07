package app.myfinhub.android.feature.money

import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import kotlin.math.abs

internal fun accountActivityItems(
    accountId: String,
    items: List<ActivityItem>,
): List<ActivityItem> {
    val id = accountId.trim()
    if (id.isBlank()) return emptyList()
    return items.mapNotNull { item ->
        // The group is displayed once. Account-specific context uses the actual
        // signed sum of its ordered legs, not its gross payment amount.
        item.sharedPurchase?.let { group ->
            val movement = group.accountMovement(id) ?: return@mapNotNull null
            return@mapNotNull item.copy(amount = movement / 100.0,
                kind = when {
                    movement < 0L -> ActivityKind.EXPENSE
                    movement > 0L -> ActivityKind.INCOME
                    else -> ActivityKind.TRANSFER
                })
        }
        val affectsAccount = item.accountId == id || item.fromAccountId == id || item.toAccountId == id
        if (!affectsAccount) return@mapNotNull null
        if (item.kind != ActivityKind.TRANSFER) return@mapNotNull item

        val directionalAmount = when (id) {
            item.fromAccountId -> -abs(item.amount)
            item.toAccountId -> abs(item.amount)
            else -> item.amount
        }
        item.copy(amount = directionalAmount)
    }
}

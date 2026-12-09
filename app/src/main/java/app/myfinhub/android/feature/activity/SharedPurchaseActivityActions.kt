package app.myfinhub.android.feature.activity

import app.myfinhub.android.core.data.CREDIT_ACCOUNT_ID
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.lendingActionDate
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.sharedPurchaseReviewSnapshot
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** All operations are addressed to the exact reviewed raw closure. Never pass
 * a single grouped row into the generic Activity mutation actions. */
sealed interface SharedPurchaseActivityOperation {
    data class Edit(val fields: SharedPurchaseGroupFields) : SharedPurchaseActivityOperation
    data object DeleteGroup : SharedPurchaseActivityOperation
    data class Repay(val fields: SharedPurchaseRepaymentFields, val editExisting: Boolean) : SharedPurchaseActivityOperation
    data object DeleteRepayment : SharedPurchaseActivityOperation
}

/** Explicit personal allocation; the amount is never the gross payment. */
data class SharedPurchasePersonalPartFields(
    val id: String,
    val label: String = "",
    val category: String = "",
    val subcategory: String = "",
    val amount: String = "",
)

data class SharedPurchaseGroupFields(
    val date: String,
    val gross: String,
    val thirdParty: String,
    val paymentAccount: String,
    val reimbursementAccount: String,
    val person: String,
    val category: String,
    val subcategory: String,
    val note: String,
    val merchant: String,
    val personalParts: List<SharedPurchasePersonalPartFields>? = null,
) {
    internal val personalCents: Long?
        get() {
            val total = gross.toCurrencyCentsOrNull() ?: return null
            val third = thirdParty.toCurrencyCentsOrNull() ?: return null
            return (total - third).takeIf { total > 0 && third in 1..total }
        }

    internal fun draft(immediate: Boolean): SharedPurchaseDraft {
        require(runCatching { lendingActionDate(date) }.isSuccess)
        val personal = requireNotNull(personalCents)
        require(paymentAccount.isNotBlank() && paymentAccount != CREDIT_ACCOUNT_ID)
        if (immediate) require(reimbursementAccount.isNotBlank() && reimbursementAccount != CREDIT_ACCOUNT_ID)
        else require(person.isNotBlank())
        require(personal > 0 || merchant.isBlank())
        val parts = personalParts?.let { rows ->
            require(personal > 0 && rows.size >= 2 && rows.map { it.id }.distinct().size == rows.size)
            var total = 0L
            JsonArray(rows.map { row ->
                require(row.id.isNotBlank() && row.category.isNotBlank())
                val cents = requireNotNull(row.amount.toCurrencyCentsOrNull())
                require(cents > 0 && cents <= personal - total)
                total += cents
                JsonObject(buildMap {
                    put("id", JsonPrimitive(row.id))
                    put("label", JsonPrimitive(row.label.trim()))
                    put("category", JsonPrimitive(row.category.trim()))
                    row.subcategory.trim().takeIf(String::isNotBlank)?.let { put("subcategory", JsonPrimitive(it)) }
                    put("amount", JsonPrimitive(cents / 100.0))
                    put("kind", JsonPrimitive("expense"))
                })
            }).also { require(total == personal) }
        }
        if (personal > 0 && parts == null) require(category.isNotBlank())
        return SharedPurchaseDraft(
            mode = if (immediate) SharedPurchaseMode.IMMEDIATE else SharedPurchaseMode.ADVANCE,
            date = date,
            grossAmount = requireNotNull(gross.toCurrencyCentsOrNull()) / 100.0,
            thirdPartyAmount = requireNotNull(thirdParty.toCurrencyCentsOrNull()) / 100.0,
            paymentAccountId = paymentAccount,
            reimbursementAccountId = reimbursementAccount.takeIf { immediate },
            person = person.trim().takeIf(String::isNotBlank),
            category = category.takeIf { personal > 0 && parts == null }.orEmpty(),
            subcategory = subcategory.takeIf { personal > 0 && parts == null && it.isNotBlank() },
            note = note,
            counterpartyId = merchant.takeIf { personal > 0 && it.isNotBlank() },
            personalParts = parts,
        )
    }
}

data class SharedPurchaseRepaymentFields(
    val date: String,
    val amount: String,
    val account: String,
    val note: String,
)

private fun moneyText(cents: Long): String = java.math.BigDecimal.valueOf(cents, 2).toPlainString()

internal fun JsonObject.initialGroupFields(): SharedPurchaseGroupFields {
    val group = sharedPurchaseReviewSnapshot()
    val root = group.root
    val own = group.own
    return SharedPurchaseGroupFields(
        date = root.string("date").orEmpty(),
        gross = moneyText(group.grossCents), thirdParty = moneyText(group.thirdPartyCents),
        paymentAccount = (root.string("fromAccountId") ?: root.string("accountId")).orEmpty(),
        reimbursementAccount = root.string("toAccountId").orEmpty(),
        person = root.string("person").orEmpty(),
        category = own?.string("category").orEmpty(),
        subcategory = own?.string("subcategory").orEmpty(),
        note = root.string("note").orEmpty(),
        merchant = own?.string("counterpartyId").orEmpty(),
        personalParts = own?.takeIf { it.string("kind") == "split" }?.array("parts")?.map { element ->
            val row = element as JsonObject
            SharedPurchasePersonalPartFields(
                id = requireNotNull(row.string("id")), label = row.string("label").orEmpty(),
                category = requireNotNull(row.string("category")), subcategory = row.string("subcategory").orEmpty(),
                amount = moneyText(requireNotNull(row.number("amount")?.let(::exactCanonicalMoneyCentsOrNull))),
            )
        },
    )
}

internal fun JsonObject.initialRepaymentFields(targetId: String, today: LocalDate): SharedPurchaseRepaymentFields {
    val group = sharedPurchaseReviewSnapshot()
    val old = group.repayments.singleOrNull { it.string("id") == targetId }
    return SharedPurchaseRepaymentFields(
        date = old?.string("date") ?: maxOf(today.toString(),group.root.string("date").orEmpty()),
        amount = old?.number("amount")?.let { java.math.BigDecimal.valueOf(it).toPlainString() }.orEmpty(),
        account = old?.string("accountId").orEmpty(),
        note = old?.string("note").orEmpty(),
    )
}

/** A distinct imported personal note must not be erased by the common single-note
 * editable-group schema. This restriction does not prevent explicit deletion. */
internal fun JsonObject.hasDistinctOwnNote(): Boolean {
    val group = sharedPurchaseReviewSnapshot()
    return group.own?.string("note")?.let { it.isNotBlank() && it != group.root.string("note").orEmpty() } == true
}


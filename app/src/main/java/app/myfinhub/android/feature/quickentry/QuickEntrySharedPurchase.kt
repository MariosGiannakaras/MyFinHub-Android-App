package app.myfinhub.android.feature.quickentry

import app.myfinhub.android.core.data.CREDIT_ACCOUNT_ID
import app.myfinhub.android.core.data.lendingActionDate
import app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class QuickEntryExpenseShareMode(val label: String) {
    OWN("Δικό μου έξοδο"),
    IMMEDIATE("Άμεση εξυπηρέτηση"),
    ADVANCE("Προκαταβολή"),
}

internal val QuickEntryUiState.isGroupedExpense get() = expenseShareMode != QuickEntryExpenseShareMode.OWN
internal val QuickEntryUiState.canUseExpenseShares get() =
    sharedPurchaseAvailable && kind == QuickEntryKind.EXPENSE && recurringId.isBlank() &&
        !multiFunding && !receiptDraft && !bankAlertDraft && !debitExpenseRequiresAccountChoice && !feeEnabled

internal val QuickEntryUiState.sharedPurchaseAccounts get() = accounts.filter { account ->
    account.kind != "credit" && account.id != CREDIT_ACCOUNT_ID && account.id.isNotBlank() &&
        account.id == account.id.trim() && accounts.count { it.id == account.id } == 1
}

internal val QuickEntryUiState.personalShareCents: Long?
    get() {
        val gross = amountText.toCurrencyCentsOrNull() ?: return null
        val third = thirdPartyAmountText.toCurrencyCentsOrNull() ?: return null
        return (gross - third).takeIf { gross > 0 && third in 1..gross }
    }

internal fun QuickEntryUiState.sharedPurchaseProblem(): String? {
    if (!isGroupedExpense) return null
    if (!sharedPurchaseAvailable) return SHARED_PURCHASE_DEPLOYMENT_PENDING
    if (!canUseExpenseShares) return "Ασυμβίβαστος τύπος ή πηγή ομαδοποιημένης πληρωμής."
    if (runCatching { lendingActionDate(dateText) }.isFailure) return "Συμπλήρωσε έγκυρη ημερομηνία."
    val own = personalShareCents ?: return "Το ποσό τρίτου πρέπει να είναι θετικό και έως το συνολικό ποσό."
    if (sharedPurchaseAccounts.none { it.id == accountId }) return "Διάλεξε διαθέσιμο λογαριασμό πληρωμής."
    if (expenseShareMode == QuickEntryExpenseShareMode.IMMEDIATE &&
        sharedPurchaseAccounts.none { it.id == reimbursementAccountId }
    ) return "Διάλεξε λογαριασμό άμεσης επιστροφής."
    if (expenseShareMode == QuickEntryExpenseShareMode.ADVANCE && person.isBlank())
        return "Συμπλήρωσε το πρόσωπο της προκαταβολής."
    if (personalSplitEnabled) {
        if (own <= 0L || splitParts.size !in 2..12 || splitTotalCents != own)
            return "Το άθροισμα των μερών πρέπει να ισούται με το προσωπικό έξοδο."
        for (part in splitParts) {
            val option = expenseCategories.singleOrNull { it.name == part.category }
                ?: return "Διάλεξε διαθέσιμη κατηγορία για κάθε μέρος."
            if (part.subcategory.isNotBlank() && part.subcategory !in option.subcategories)
                return "Διάλεξε διαθέσιμη υποκατηγορία για κάθε μέρος."
        }
    }
    if (own > 0) {
        if (!personalSplitEnabled) {
            val option = expenseCategories.singleOrNull { it.name == category }
                ?: return "Διάλεξε διαθέσιμη κατηγορία προσωπικού εξόδου."
            if (subcategory.isNotBlank() && subcategory !in option.subcategories)
                return "Διάλεξε διαθέσιμη υποκατηγορία."
        }
        if (counterpartyId.isNotBlank() &&
            counterparties.singleOrNull { it.id == counterpartyId }?.kind != "merchant")
            return "Επίλεξε διαθέσιμο έμπορο."
    } else if (counterpartyId.isNotBlank()) return "Αφαίρεσε τη σύνδεση εμπόρου χωρίς προσωπικό έξοδο."
    return null
}

internal fun QuickEntryUiState.sharedPurchaseDraft(): SharedPurchaseDraft {
    require(isGroupedExpense)
    require(sharedPurchaseProblem() == null)
    val own = requireNotNull(personalShareCents)
    val immediate = expenseShareMode == QuickEntryExpenseShareMode.IMMEDIATE
    return SharedPurchaseDraft(
        mode = if (immediate) SharedPurchaseMode.IMMEDIATE else SharedPurchaseMode.ADVANCE,
        date = dateText,
        grossAmount = requireNotNull(amountText.toCurrencyCentsOrNull()) / 100.0,
        thirdPartyAmount = requireNotNull(thirdPartyAmountText.toCurrencyCentsOrNull()) / 100.0,
        paymentAccountId = accountId,
        reimbursementAccountId = reimbursementAccountId.takeIf { immediate },
        person = person.trim().takeIf(String::isNotBlank),
        category = category.takeIf { own > 0 && !personalSplitEnabled }.orEmpty(),
        subcategory = subcategory.takeIf { own > 0 && !personalSplitEnabled && it.isNotBlank() },
        note = note,
        counterpartyId = counterpartyId.takeIf { own > 0 && it.isNotBlank() },
        personalParts = if (personalSplitEnabled) JsonArray(splitParts.map { part ->
            JsonObject(buildMap {
                put("id", JsonPrimitive(part.id))
                put("label", JsonPrimitive(part.label.trim()))
                put("category", JsonPrimitive(part.category))
                part.subcategory.takeIf(String::isNotBlank)?.let { put("subcategory", JsonPrimitive(it)) }
                put("amount", JsonPrimitive(requireNotNull(part.amount)))
                put("kind", JsonPrimitive("expense"))
            })
        }) else null,
    )
}

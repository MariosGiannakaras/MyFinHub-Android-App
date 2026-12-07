package app.myfinhub.android.feature.activity

/** A read-only presentation of validated canonical postings. These fields are
 * never serialized back as new finance wire fields or substituted for the ledger. */
data class ActivitySharedPurchaseLeg(
    val eventId: String,
    val roleLabel: String,
    val accountId: String,
    val accountLabel: String,
    val cents: Long,
)

data class ActivitySharedPurchase(
    val rootId: String,
    val ownId: String?,
    val immediate: Boolean,
    val grossCents: Long,
    val personalCents: Long,
    val thirdPartyCents: Long,
    val person: String?,
    val rootNote: String,
    val ownNote: String?,
    val counterpartyLabel: String?,
    val legs: List<ActivitySharedPurchaseLeg>,
    val repaymentIds: List<String>,
    val linkedOutstandingCents: Long,
) {
    val modeLabel: String get() = if (immediate) "Άμεση εξυπηρέτηση" else "Προκαταβολή"
    val memberIds: Set<String> get() = setOfNotNull(rootId, ownId)
    fun accountMovement(accountId: String): Long? =
        legs.filter { it.accountId == accountId }.takeIf { it.isNotEmpty() }?.sumOf { it.cents }

    internal fun searchText(): String = listOfNotNull(
        modeLabel, person, rootNote, ownNote, counterpartyLabel, rootId, ownId,
        if (personalCents > 0) "Προσωπικό έξοδο" else null,
        legs.joinToString(" ") { "${it.accountId} ${it.accountLabel} ${it.roleLabel}" },
    ).filter(String::isNotBlank).joinToString(" ")
}

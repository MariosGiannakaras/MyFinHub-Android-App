package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Accepted Web #704 wire allocation. Gross outflow is not actual spending. */
data class CanonicalLoanAllocation(val principalCents: Long, val interestCents: Long, val feeCents: Long) {
    val principal: Double get() = principalCents / 100.0
    val interest: Double get() = interestCents / 100.0
    val fee: Double get() = feeCents / 100.0
    val spending: Double get() = (interestCents + feeCents) / 100.0
}

internal fun JsonObject.liabilityCents(key: String): Long? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
        ?.let { number(key) }?.let { value ->
            runCatching { moneyToCents(value) }.getOrNull()?.takeIf {
                abs(value * 100.0 - it) <= 1e-6
            }
        }

internal fun JsonObject.canonicalLoanAllocation(): CanonicalLoanAllocation? {
    if (string("kind") != "loan_payment") return null
    val gross = liabilityCents("amount")?.takeIf { it > 0 } ?: return null
    val allocation = get("loanAllocation") as? JsonObject ?: return null
    if (allocation.keys != setOf("principal", "interest", "fee")) return null
    val principal = allocation.liabilityCents("principal")?.takeIf { it in 0..gross && allocation.number("principal")!! >= 0.0 } ?: return null
    val interest = allocation.liabilityCents("interest")?.takeIf { it in 0..(gross - principal) && allocation.number("interest")!! >= 0.0 } ?: return null
    val fee = allocation.liabilityCents("fee")?.takeIf { it == gross - principal - interest && allocation.number("fee")!! >= 0.0 } ?: return null
    return CanonicalLoanAllocation(principal, interest, fee)
}

/** Historical event kinds have an implicit installment; the new kind explicitly allows zero. */
internal fun JsonObject.canonicalLoanInstallmentCount(): Int {
    val raw = number("installmentCount")
    val whole = raw?.takeIf { it.isFinite() && it % 1.0 == 0.0 && it <= Int.MAX_VALUE }
    return if (string("kind") == "loan_payment") {
        // Pre-contract imported kind without either new field retains the old
        // implicit installment. Valid #704 rows always carry an explicit count.
        if ("loanAllocation" !in this && "installmentCount" !in this) return 1
        if ((get("installmentCount") as? JsonPrimitive)?.isString == false && whole != null && whole >= 0)
            whole.toInt() else 0
    } else whole?.takeIf { it > 0 }?.toInt() ?: 1
}

/** This is verified principal evidence, never the gross scheduled balance. */
sealed interface CanonicalLoanPrincipalProjection {
    data class Known(val principal: Double, val baselineDate: String) : CanonicalLoanPrincipalProjection
    data class Unknown(val reason: String) : CanonicalLoanPrincipalProjection
    data class Invalid(val reason: String) : CanonicalLoanPrincipalProjection
}

internal fun String.isLoanDate(): Boolean = matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) &&
    runCatching { LocalDate.parse(this).year in 1..9999 }.getOrDefault(false)

/** Closing-day baseline: earlier/same-day payments are already included; a later
 * unallocated historical payment makes principal unknown, never zero or gross. */
internal fun JsonObject.evidencedLoanPrincipal(
    payments: List<JsonObject>, asOf: String,
): CanonicalLoanPrincipalProjection {
    fun invalid(reason: String) = CanonicalLoanPrincipalProjection.Invalid(reason)
    fun unknown(reason: String) = CanonicalLoanPrincipalProjection.Unknown(reason)
    if (!asOf.isLoanDate()) return invalid("invalid-date")
    if ("principalBaseline" !in this) return if ("principalEvidenceHistory" in this)
        invalid("invalid-history") else unknown("missing-baseline")
    val baseline = get("principalBaseline") as? JsonObject ?: return invalid("invalid-baseline")
    if (baseline.keys != setOf("date", "principal")) return invalid("invalid-baseline")
    val date = baseline.string("date")?.takeIf { it.isLoanDate() } ?: return invalid("invalid-date")
    var remaining = baseline.liabilityCents("principal")?.takeIf { it >= 0 && baseline.number("principal")!! >= 0.0 } ?: return invalid("invalid-baseline")
    if ("principalEvidenceHistory" in this) {
        val history = get("principalEvidenceHistory") as? JsonArray ?: return invalid("invalid-history")
        if (history.size > 1000 || history.any { item ->
                val row = item as? JsonObject ?: return@any true
                val reason = row["reason"] as? JsonPrimitive
                row.keys != setOf("date", "principal", "reason") ||
                    row.string("date")?.isLoanDate() != true ||
                    row.liabilityCents("principal")?.let { it >= 0 && row.number("principal")!! >= 0.0 } != true ||
                    reason?.isString != true || reason.content.isBlank() ||
                    reason.content.codePointCount(0, reason.content.length) > 500
            }) return invalid("invalid-history")
    }
    if (asOf < date) return unknown("before-baseline")
    val seen = mutableSetOf<String>()
    var incomplete = false
    for (payment in payments) {
        val paymentDate = payment.string("date")?.takeIf { it.isLoanDate() } ?: return invalid("invalid-date")
        if (paymentDate <= date || paymentDate > asOf) continue
        val id = payment.string("id")?.takeIf(String::isNotBlank) ?: return invalid("invalid-payment")
        if (!seen.add(id)) return invalid("duplicate-payment")
        if (payment.string("kind") != "loan_payment" || "loanAllocation" !in payment) {
            incomplete = true
            continue
        }
        val allocation = payment.canonicalLoanAllocation() ?: return invalid("invalid-payment")
        if (allocation.principalCents > remaining) return invalid("excess-principal")
        remaining -= allocation.principalCents
    }
    return if (incomplete) unknown("unallocated-payment")
        else CanonicalLoanPrincipalProjection.Known(remaining / 100.0, date)
}

/** Until a compatible backend and dedicated writer are accepted, freeze linked
 * rows and new evidence at the common mutable-save boundary. Older Android
 * metadata/correction code must not silently erase the upstream anchor. */
internal fun CanonicalFinanceDocument.requireUnchangedLoanLiabilityEvidence(previous: CanonicalFinanceDocument) {
    fun loans(document: CanonicalFinanceDocument): List<JsonObject> {
        val overrides = document.state.obj("loanOverrides")
        return document.seed.array("loans").filterIsInstance<JsonObject>().map {
            (overrides[it.string("id").orEmpty()] as? JsonObject) ?: it
        } + document.state.array("customLoans").filterIsInstance<JsonObject>()
    }
    val oldLoans = loans(previous)
    val newLoans = loans(this)
    val oldEvents = previous.state.array("events").filterIsInstance<JsonObject>()
    val newEvents = state.array("events").filterIsInstance<JsonObject>()
    val protectedIds = ((oldLoans + newLoans).filter {
        "principalBaseline" in it || "principalEvidenceHistory" in it
    }.mapNotNull { it.string("id") } + (oldEvents + newEvents).filter {
        it.string("kind") == "loan_payment" || "loanAllocation" in it
    }.mapNotNull { it.string("loanId") }).toSet()
    val message = "Τα τεκμηριωμένα στοιχεία υποχρέωσης είναι μόνο για προβολή έως τη συμβατή αποθήκευση."
    // A cross-kind allocation must also never be added or stripped, even
    // when an invalid imported row has no loan ID.
    require(oldEvents.filter { "loanAllocation" in it } == newEvents.filter { "loanAllocation" in it }) { message }
    if (protectedIds.isEmpty()) return
    fun protectedLoans(rows: List<JsonObject>) = rows.filter { it.string("id") in protectedIds }
    fun protectedEvents(rows: List<JsonObject>) = rows.filter { it.string("loanId") in protectedIds }
    require(protectedLoans(oldLoans) == protectedLoans(newLoans) &&
        protectedEvents(oldEvents) == protectedEvents(newEvents) &&
        protectedIds.all { previous.state.obj("loanExtra")[it] == state.obj("loanExtra")[it] }) { message }
    val payerIds = protectedEvents(oldEvents).filter { it.string("kind") == "loan_payment" }
        .mapNotNull { it.string("accountId") }.toSet()
    if (payerIds.isNotEmpty()) {
        fun payerKinds(document: CanonicalFinanceDocument) = document.canonicalAccounts()
            .filter { it.id in payerIds }.map { it.id to it.kind }
        require(payerKinds(previous) == payerKinds(this)) { message }
    }
}

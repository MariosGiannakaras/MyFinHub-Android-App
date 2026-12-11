package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Accepted Web #713 introduces explicit recurring cycles, dated price history
 * and analytical expense preferences. Until their native editors and projections
 * are verified and enabled, preserve these raw records at every mutable-save boundary.
 * The presence of a wire key matters even for malformed imported data.
 */
internal const val EXPANDED_FINANCE_METADATA_READ_ONLY =
    "Η κίνηση περιέχει νεότερα οικονομικά στοιχεία που δεν υποστηρίζονται ακόμη για επεξεργασία."

private fun CanonicalFinanceDocument.cycleMarkedEvents(): List<JsonObject> =
    state.array("events").filterIsInstance<JsonObject>().filter { "recurringCycle" in it }

private data class RecurringMetadataRow(
    val storage: String,
    val key: String?,
    val value: JsonElement,
) {
    val id: String? get() = (value as? JsonObject)?.string("id")
    val hasPriceHistory: Boolean get() = (value as? JsonObject)?.containsKey("priceHistory") == true
}

private fun CanonicalFinanceDocument.recurringMetadataRows(): List<RecurringMetadataRow> =
    seed.array("recurring").map { RecurringMetadataRow("seed", null, it) } +
        state.obj("recurringOverrides").toSortedMap().map { (key, value) ->
            RecurringMetadataRow("override", key, value)
        } +
        state.array("recurringCustom").map { RecurringMetadataRow("custom", null, it) }

/** Include the override's storage identity as well as its possibly damaged
 * payload ID, and the definitions targeted by explicit cycle evidence. */
internal fun CanonicalFinanceDocument.expandedRecurringProtectedIds(): Set<String> =
    (recurringMetadataRows().filter { it.hasPriceHistory }
        .flatMap { listOfNotNull(it.key, it.id) } +
        cycleMarkedEvents().mapNotNull { it.string("recurringId") }).toSet()

internal fun CanonicalFinanceDocument.requireUnchangedExpandedFinanceMetadata(
    previous: CanonicalFinanceDocument,
) {
    val recurringIds = previous.expandedRecurringProtectedIds() + expandedRecurringProtectedIds()
    fun linkedEvents(doc: CanonicalFinanceDocument) = doc.state.array("events").filterIsInstance<JsonObject>()
        .filter { "recurringCycle" in it || it.string("recurringId") in recurringIds }
    val eventIds = (linkedEvents(previous) + linkedEvents(this)).mapNotNull { it.string("id") }.toSet()
    fun protectedEvents(doc: CanonicalFinanceDocument) =
        doc.state.array("events").filterIsInstance<JsonObject>().filter {
            "recurringCycle" in it || it.string("id") in eventIds || it.string("recurringId") in recurringIds
        }
    require(protectedEvents(previous) == protectedEvents(this)) { EXPANDED_FINANCE_METADATA_READ_ONLY }

    fun protectedRecurring(doc: CanonicalFinanceDocument) =
        doc.recurringMetadataRows().filter {
            it.hasPriceHistory || it.key in recurringIds || it.id in recurringIds
        }
    require(protectedRecurring(previous) == protectedRecurring(this)) { EXPANDED_FINANCE_METADATA_READ_ONLY }

    // Do not turn omission into a clear, or infer a new category classification.
    // The full object (including unknown fields and historical overrides) is
    // retained; existing ordinary expense posting remains independent.
    require(previous.state.obj("settings")["expenseAnalysis"] == state.obj("settings")["expenseAnalysis"]) {
        EXPANDED_FINANCE_METADATA_READ_ONLY
    }
}

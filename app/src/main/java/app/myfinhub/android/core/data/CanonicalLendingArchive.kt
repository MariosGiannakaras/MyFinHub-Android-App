package app.myfinhub.android.core.data

import java.time.OffsetDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

private const val ARCHIVE_FIELD = "archivedLendingPeople"

/** Keep the exact optional source array for review and replay. Malformed legacy
 * metadata must not be silently overwritten; Web accepts at most 10,000 strings
 * of at most 1,000 UTF-16 code units each. */
private fun CanonicalFinanceDocument.archiveSource(): JsonArray? {
    val raw = settingsObject()[ARCHIVE_FIELD] ?: return null
    require(raw is JsonArray) { "Η λίστα αρχείου χρειάζεται έλεγχο." }
    archiveNames(raw)
    return raw
}

private fun archiveNames(raw: JsonArray?): List<String> {
    require(raw == null || raw.size <= 10_000)
    return raw.orEmpty().map {
        require(it is JsonPrimitive && it.isString && it.content.length <= 1_000) {
            "Η λίστα αρχείου χρειάζεται έλεγχο."
        }
        it.content
    }
}

data class CanonicalLendingArchiveReview(
    val person: String,
    val archived: Boolean,
    val expectedArchive: JsonArray?,
) {
    internal fun desired(): JsonArray {
        require(person.isNotBlank() && person == person.trim() && person.length <= 1_000)
        val names = archiveNames(expectedArchive).toMutableSet()
        require((person in names) != archived) { "Η κατάσταση του προσώπου έχει ήδη αλλάξει." }
        if (archived) names.add(person) else names.remove(person)
        require(names.size <= 10_000) { "Η λίστα αρχείου είναι πλήρης." }
        return JsonArray(names.sorted().map(::JsonPrimitive))
    }

    internal fun toJson(): JsonObject = JsonObject(buildMap {
        put("person", JsonPrimitive(person))
        put("archived", JsonPrimitive(archived))
        expectedArchive?.let { put("expectedArchive", it) }
    })

    companion object {
        internal fun fromJson(raw: JsonObject): CanonicalLendingArchiveReview {
            val person = raw["person"] as? JsonPrimitive ?: error("Missing lending person")
            val archived = raw["archived"] as? JsonPrimitive ?: error("Missing archive direction")
            require(person.isString && !archived.isString)
            val expected = raw["expectedArchive"]?.let {
                require(it is JsonArray)
                it
            }
            return CanonicalLendingArchiveReview(
                person.content, requireNotNull(archived.booleanOrNull), expected,
            ).also { it.desired() }
        }
    }
}

private fun CanonicalFinanceDocument.requireArchivePerson(person: String) {
    // Match Web lendingRows by exact canonical name. Seeded and settled people
    // are eligible, but a stale preference alone cannot authorize a new write.
    require(canonicalLendingPersonRows().any { it.person == person }) {
        "Το πρόσωπο δεν υπάρχει πλέον."
    }
}

fun CanonicalFinanceDocument.reviewLendingArchive(
    person: String, archived: Boolean,
): CanonicalLendingArchiveReview {
    requireArchivePerson(person)
    return CanonicalLendingArchiveReview(person, archived, archiveSource()).also { it.desired() }
}

/** Presentation metadata only: no events, seed, plans or balances are edited.
 * Full archive-array CAS protects a reviewed change against concurrent edits.
 * Other settings are read from the current revision, never from the review. */
data class SetCanonicalLendingArchive(
    val review: CanonicalLendingArchiveReview,
    val nowIso: String,
) : CanonicalFinanceMutation {
    override val description = if (review.archived) "Αρχειοθέτηση προσώπου" else "Επαναφορά προσώπου"

    internal fun satisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        OffsetDateTime.parse(nowIso)
        document.requireArchivePerson(review.person)
        document.archiveSource() == review.desired()
    }.getOrDefault(false)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        OffsetDateTime.parse(nowIso)
        document.requireArchivePerson(review.person)
        val desired = review.desired()
        val actual = document.archiveSource()
        if (actual == desired) return document
        require(actual == review.expectedArchive) {
            "Η λίστα αρχείου άλλαξε σε άλλη συσκευή. Έλεγξε ξανά την ενέργεια."
        }
        val settings = document.settingsObject().updated(ARCHIVE_FIELD, desired)
        return document.withMutableState(document.state.updated("settings", settings), nowIso)
    }
}

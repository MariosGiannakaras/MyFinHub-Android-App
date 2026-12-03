package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Web ContextualQuickAdd recurringId-linked normal expense and recurring.ts due dates. */
class WebLinkedRecurringPaymentMutationParityTest {
    private val now="2026-10-17T10:00:00Z"
    private val doc=CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{
        "accounts":[{"id":"salary","name":"Μισθοδοσία","kind":"bank",
          "bankAccountCategory":"payroll"},{"id":"cash","kind":"cash"}],
        "snapshots":[{"date":"2026-10-01","balances":{"salary":500,"cash":200}}],
        "transactions":[],
        "recurring":[
          {"id":"rent","name":"Ενοίκιο","amount":100,"day":20,
           "accountId":"salary","category":"Σπίτι","subcategory":"Ενοίκια","active":true},
          {"id":"paused","name":"Παλιό","amount":10,"day":16,
           "accountId":"salary","category":"Άλλο","active":true}
        ]
      },"state":{
        "recurringOverrides":{"paused":{"id":"paused","name":"Νέο ποσό",
          "amount":20,"day":16,"accountId":"salary",
          "category":"Άλλο","active":false,"status":"paused"}},
        "recurringCustom":[
          {"id":"custom","name":"Cloud","amount":30,"day":18,
           "accountId":"salary","category":"Ψηφιακά","subcategory":"Cloud","active":true}
        ],"events":[],"settings":{}
      }}
    """.trimIndent()).jsonObject)

    @Test fun linkedRecurringExpenseSettlesCurrentMonthAndRecomputesTypicalDay() {
        val item=doc.allCanonicalRecurringItems().first { it.id=="rent" }
        assertEquals(LocalDate.parse("2026-10-20"),
            doc.nextCanonicalRecurringDate(item,LocalDate.parse("2026-10-10")))
        val intent=createCanonicalRecurringPaymentMutation(doc,"rent","2026-10-05",
            "salary","stable-rent",now)
        val paid=intent.apply(doc)
        val event=paid.canonicalEvents().single()
        assertEquals("expense",event.kind)
        assertEquals(100.0,event.amount,0.001)
        assertEquals("Σπίτι",event.category)
        assertEquals("Ενοίκια",event.subcategory)
        assertEquals("rent",(paid.state.array("events").single() as JsonObject).string("recurringId"))
        assertEquals(400.0,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals(100.0,paid.monthlyFlow("2026-10","2026-10-17").expense,0.001)
        assertEquals(5,paid.canonicalTypicalRecurringPaymentDay(item))
        assertEquals(LocalDate.parse("2026-11-05"),
            paid.nextCanonicalRecurringDate(item,LocalDate.parse("2026-10-10")))
        assertEquals(paid.raw,intent.apply(paid).raw)
    }

    @Test fun customAndSeedOverridePaymentsKeepIdentityWithoutDuplicateSchedules() {
        val custom=createCanonicalRecurringPaymentMutation(doc,"custom","2026-10-17",
            "salary","custom-charge",now,amount=32.0).apply(doc)
        assertEquals(32.0,custom.canonicalEvents().single().amount,0.001)
        assertEquals("Cloud",custom.canonicalEvents().single().subcategory)
        assertEquals("custom",(custom.state.array("events").single() as JsonObject)
            .string("recurringId"))
        val override=createCanonicalRecurringPaymentMutation(doc,"paused","2026-10-17",
            "salary","override-charge",now).apply(doc)
        assertEquals(20.0,override.canonicalEvents().single().amount,0.001)
        assertEquals("paused",(override.state.array("events").single() as JsonObject)
            .string("recurringId"))
        assertEquals(3,doc.allCanonicalRecurringItems().size)
    }

    @Test fun rejectsUnknownIdWrongKindInvalidAccountAndBadAmount() {
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalRecurringPaymentMutation(doc,"unknown","2026-10-17",
                "salary","bad-id",now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalRecurringPaymentMutation(doc,"rent","2026-10-17",
                "unavailable","bad-account",now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalRecurringPaymentMutation(doc,"rent","2026-10-17",
                "salary","bad-money",now,amount=-20.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalTransactionEntryMutation(doc,
                CanonicalTransactionEntryDraft(kind="transfer",date="2026-10-17",
                    amount=5.0,fromAccountId="salary",toAccountId="salary",
                    recurringId="rent"),"bad-kind",now)
        }
    }

    @Test fun correctionPreservesRecurringIdentityAndRecomputesActualMonthAndBalances() {
        val paid = createCanonicalRecurringPaymentMutation(doc, "rent", "2026-10-05",
            "salary", "payment", now).apply(doc)
        val before = requireNotNull(paid.uniqueCorrectableEvent("payment"))
        assertTrue(paid.correctableExpenseSnapshots().isEmpty())
        val edit = EditCanonicalActivity("payment", "Διορθωμένο", "Σπίτι", "2026-11-06T10:00:00Z",
            date = "2026-11-05", eventCorrection = CanonicalEventCorrection(before,
                CanonicalEventCorrectionFields(84.51, accountId = "cash")))
        val pending = PendingCanonicalMutationIntent.fromMutation(edit, "recurring-correction")
        val corrected = pending.asMutation().apply(paid)
        assertTrue(pending.isSatisfiedBy(corrected))
        assertEquals(corrected.raw, edit.apply(corrected).raw)
        val raw = corrected.state.array("events").single() as JsonObject
        assertEquals("rent", raw.string("recurringId"))
        assertEquals("payment", raw.string("id"))
        assertEquals(before.string("createdAt"), raw.string("createdAt"))
        assertEquals(paid.allCanonicalRecurringItems(), corrected.allCanonicalRecurringItems())
        assertEquals(0, corrected.canonicalRecurringActualPayments("rent", "2026-10-01", "2026-10-31").count)
        assertEquals(84.51, corrected.canonicalRecurringActualPayments("rent", "2026-11-01", "2026-11-30").totalAmount, 0.001)
        assertEquals("2026-11-05", corrected.canonicalRecurringPaymentHistory("rent").lastPaymentDateIso)
        assertEquals(500.0, corrected.accountBalances("2026-11-05")["salary"]!!, 0.001)
        assertEquals(115.49, corrected.accountBalances("2026-11-05")["cash"]!!, 0.001)
        assertFalse(pending.isSatisfiedBy(paid))
        val stale = paid.withMutableState(paid.state.updated("events",
            JsonArray(listOf(before.updated("note", JsonPrimitive("Άλλη αλλαγή"))))), now)
        assertTrue(runCatching { pending.asMutation().apply(stale) }.isFailure)
        val duplicate = paid.withMutableState(paid.state.updated("recurringCustom", JsonArray(listOf(
            Json.parseToJsonElement("""{"id":"rent","name":"Duplicate","amount":100,"day":20,"accountId":"salary","active":true}""")
        ))), now)
        assertTrue(duplicate.correctableEventSnapshots().isEmpty())
        assertTrue(runCatching { edit.apply(duplicate) }.isFailure)
        val missing = paid.copy(raw = paid.raw.updated("seed", paid.seed.updated("recurring", JsonArray(emptyList()))))
        assertTrue(missing.correctableEventSnapshots().isEmpty())
        assertTrue(runCatching { edit.apply(missing) }.isFailure)
        assertTrue(runCatching {
            EditCanonicalActivity("payment", "Πληρωμή", "Σπίτι", now, date = "2026-11-05").apply(paid)
        }.isFailure)
    }
}

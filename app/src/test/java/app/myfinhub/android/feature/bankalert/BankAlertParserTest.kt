package app.myfinhub.android.feature.bankalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankAlertParserTest {
    // Synthetic specimens, NOT bank-issued sample messages.
    private val purchase = "Πειραιώς; Αγορά; κάρτα ****1234; 26/11/2026 14:35; 4,50 EUR; Έμπορος: TEST COFFEE; Χώρα: GR"
    private val withdrawal = "PIRAEUS; WITHDRAWAL; card XX5678; 2026-11-26 09:15; EUR 1.234,50; ATM: TEST ATM; COUNTRY: GR"

    @Test fun parsesExactCentsAndMaskedDebitPurchase() {
        val alert = requireNotNull(BankAlertParser.parse(purchase))
        assertEquals(BankAlertParser.Kind.PURCHASE, alert.kind)
        assertEquals(450L, alert.cents)
        assertEquals("2026-11-26", alert.date.toString())
        assertEquals("14:35", alert.time.toString())
        assertEquals("1234", alert.lastFour)
        assertEquals("TEST COFFEE", alert.merchant)
        assertEquals("GR", alert.country)
    }

    @Test fun parsesWithdrawalAndGreekThousandsWithoutGuessing() {
        val alert = requireNotNull(BankAlertParser.parse(withdrawal))
        assertEquals(BankAlertParser.Kind.WITHDRAWAL, alert.kind)
        assertEquals(123450L, alert.cents)
        assertEquals("TEST ATM", alert.merchant)
        assertEquals("5678", alert.lastFour)
    }

    // Only structural templates match the owner screenshot: all dates, digits,
    // amounts, balances, account and merchant names are synthetic.
    private val realShapeDebit = """
        ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
        18/10/26 08:17
        ΛΟΓ/ΜΟΣ:TEST ACCOUNT
        ΠΟΣΟ=-13 EUR (ΧΡ)
        ΛΟΓ.ΥΠΟΛ=111.22
        ΔΙΑΘ.ΥΠΟΛ=100.50
        SAMPLE OWNER SHOP CITY
    """.trimIndent()
    private val realShapeCredit = """
        ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ
        ΑΓΟΡΑ 18/10/2026 21:17
        ΚΑΡΤΑ: 1234***9876
        ΠΟΣΟ= 17.43 EUR
        ΑΠΟ: SAMPLE_TEST SHOP STREET
        ΧΩΡΑ: ΕΛΛΑΔΑ
    """.trimIndent()

    private val incomingTransfer = """
        ALERT-ΕΙΣΕΡΧΟΜΕΝΟ ΕΜΒΑΣΜΑ
        14/10/25 09:42
        ΛΟΓ/ΜΟΣ:TEST ACCOUNT
        ΠΟΣΟ=18.73 EUR (ΠΙ)
        ΛΟΓ.ΥΠΟΛ=650.25
        ΔΙΑΘ.ΥΠΟΛ=612.40
    """.trimIndent()

    @Test fun incomingTransferUsesCreditAmountNotBalancesAndNoPayerInference() {
        for (parsed in listOf(BankAlertParser.parse(incomingTransfer), BankAlertParser.parseIncomingPiraeus(incomingTransfer))) {
            val alert = requireNotNull(parsed)
            assertEquals(BankAlertParser.Kind.INCOMING_TRANSFER, alert.kind)
            assertEquals(1873L, alert.cents)
            assertEquals("2025-10-14", alert.date.toString())
            assertEquals("09:42", alert.time.toString())
            assertEquals("TEST ACCOUNT", alert.accountHint)
            assertEquals(BankAlertParser.INCOMING_TRANSFER_DESCRIPTION, alert.merchant)
            assertEquals("", alert.lastFour)
            assertEquals("", alert.country)
        }
        val copied = incomingTransfer.replace("\n", "\u00A0").replace("ΛΟΓ/ΜΟΣ:", "ΛΟΓ / ΜΟΣ : ")
        assertEquals(1873L, BankAlertParser.parse(copied)?.cents)
        assertNull(BankAlertParser.parseIncomingPiraeus(copied))
        assertEquals(1873L, BankAlertParser.parse(incomingTransfer.replace("18.73", "18,73"))?.cents)
    }

    @Test fun incomingTransferRejectsWrongDirectionCurrencyExtraFieldsAndUnsafeContent() {
        val invalid = listOf(
            incomingTransfer.replace("18.73", "-18.73"),
            incomingTransfer.replace("18.73", "+18.73"),
            incomingTransfer.replace("18.73", "0.00"),
            incomingTransfer.replace("(ΠΙ)", "(ΧΡ)"),
            incomingTransfer.replace("EUR", "USD"),
            incomingTransfer.replace("650.25", "invalid"),
            incomingTransfer.replace("14/10/25", "31/02/25"),
            incomingTransfer.replace("09:42", "28:42"),
            incomingTransfer.replace("TEST ACCOUNT", "TEST ΠΟΣΟ=3"),
            incomingTransfer.replace("TEST ACCOUNT", "1234567890123456"),
            incomingTransfer + "\nOTP 123456",
            incomingTransfer + "\n" + incomingTransfer,
            incomingTransfer + "\nΔΙΑΘ.ΥΠΟΛ=77.00",
            incomingTransfer + "\nhttps://example.invalid",
            incomingTransfer.replace("ΕΙΣΕΡΧΟΜΕΝΟ", "ΕΞΕΡΧΟΜΕΝΟ"),
        )
        invalid.forEachIndexed { index, text ->
            assertNull("invalid credit $index", BankAlertParser.parse(text))
            assertNull("invalid incoming credit $index", BankAlertParser.parseIncomingPiraeus(text))
        }
        val malformed = incomingTransfer.replace("18.73", "invalid")
        assertEquals(true, BankAlertParser.canRetainRejectedText(malformed))
        assertEquals(false, BankAlertParser.canRetainRejectedText(malformed + " OTP 123456"))
        assertEquals(false, BankAlertParser.canRetainRejectedText("123456"))
    }

    @Test fun parsesPiraeusObservedDebitShapeWithoutCardAndIgnoresBalances() {
        val alert = requireNotNull(BankAlertParser.parse(realShapeDebit))
        assertEquals(BankAlertParser.Kind.PURCHASE, alert.kind)
        assertEquals(1300L, alert.cents)
        assertEquals("2026-10-18", alert.date.toString())
        assertEquals("08:17", alert.time.toString())
        assertEquals("", alert.lastFour)
        assertEquals("TEST ACCOUNT", alert.accountHint)
        assertEquals("SAMPLE OWNER SHOP CITY", alert.merchant)
        assertEquals(330L, BankAlertParser.parse(realShapeDebit.replace("-13 EUR", "-3.30 EUR"))?.cents)
    }

    @Test fun parsesPiraeusObservedCreditShapeWithoutRetainingCardPrefix() {
        val alert = requireNotNull(BankAlertParser.parse(realShapeCredit))
        assertEquals(BankAlertParser.Kind.CREDIT_PURCHASE, alert.kind)
        assertEquals(1743L, alert.cents)
        assertEquals("9876", alert.lastFour)
        assertEquals("SAMPLE_TEST SHOP STREET", alert.merchant)
        assertEquals("GR", alert.country)
    }

    @Test fun automaticCaptureOnlyAcceptsVerifiedTransactionLayouts() {
        assertEquals(1300L, BankAlertParser.parseIncomingPiraeus(realShapeDebit)?.cents)
        assertEquals(1743L, BankAlertParser.parseIncomingPiraeus(realShapeCredit)?.cents)
        // The same exact structured message must be accepted in automatic and manual paths.
        assertEquals(1743L, BankAlertParser.parseIncomingPiraeus(
            realShapeCredit.replace("ALERT-", "ALERT\uFF0D").replace("ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ", "ΠΙΣΤΩΤΙΚΗ\u00A0ΚΑΡΤΑ"),
        )?.cents)
        assertNull(BankAlertParser.parseIncomingPiraeus(
            realShapeCredit.replace("ALERT-", "ALERT\uFF0D") + "\nOTP 123456",
        ))
        assertEquals(330L, BankAlertParser.parseIncomingPiraeus(realShapeDebit
            .replace("-13 EUR (ΧΡ)", "−3.30 EUR (XΡ)").replace("\n", "\r\n\r\n"))?.cents)
        assertNull(BankAlertParser.parseIncomingPiraeus(purchase))
        assertNull(BankAlertParser.parseIncomingPiraeus(realShapeCredit + "\nOTP 123456"))
        assertNull(BankAlertParser.parseIncomingPiraeus(realShapeDebit + "\n" + realShapeCredit))
    }

    @Test fun manualPasteAcceptsCollapsedAndWrappedVerifiedLayoutsWithoutChangingAutomaticCapture() {
        val debit = realShapeDebit.replace("\n", " ").replace("ΛΟΓ/ΜΟΣ:", "ΛΟΓ / ΜΟΣ : ")
            .replace("ΠΟΣΟ=", "ΠΟΣΟ = ").replace("SAMPLE OWNER", "SAMPLE\nOWNER")
        val credit = realShapeCredit.replace("\n", "\u00A0").replace("ΚΑΡΤΑ:", "Κάρτα : ")
            .replace("SAMPLE_TEST SHOP", "SAMPLE_TEST\tSHOP")
        val parsedDebit = requireNotNull(BankAlertParser.parse(debit))
        assertEquals(1300L, parsedDebit.cents)
        assertEquals("TEST ACCOUNT", parsedDebit.accountHint)
        assertEquals("SAMPLE OWNER SHOP CITY", parsedDebit.merchant)
        val parsedCredit = requireNotNull(BankAlertParser.parse(credit))
        assertEquals(1743L, parsedCredit.cents)
        assertEquals("9876", parsedCredit.lastFour)
        assertEquals("SAMPLE_TEST SHOP STREET", parsedCredit.merchant)
        assertEquals("GR", parsedCredit.country)
        assertNull(BankAlertParser.parseIncomingPiraeus(debit))
        assertNull(BankAlertParser.parseIncomingPiraeus(credit))
        assertNull(BankAlertParser.parseIncomingPiraeus(realShapeDebit.replace("SAMPLE OWNER", "SAMPLE\nOWNER")))
    }

    @Test fun copiedLayoutsStillRejectUnsafeAmbiguousOrIncompleteMessages() {
        val debit = realShapeDebit.replace("\n", " ")
        val credit = realShapeCredit.replace("\n", " ")
        listOf(debit + " OTP 123456", debit + " 10,00 EUR", debit + " " + debit,
            debit.replace("-13 EUR", "13 EUR"), debit.replace("111.22", "invalid"),
            debit.replace("TEST ACCOUNT", "1234567890123456"),
            debit.replace("SAMPLE OWNER SHOP CITY", "SAMPLE ΠΟΣΟ=13"),
            credit.replace("17.43 EUR", "17.43 USD"), credit.replace("1234***9876", "1234567890123456"),
            credit.replace("18/10/2026", "31/02/2026"), credit + " " + credit,
            credit.replace("SAMPLE_TEST SHOP STREET", "SAMPLE 9 EUR"), credit + " https://example.invalid",
            credit + "\u202e").forEachIndexed { index, message ->
            assertNull("invalid copied layout $index", BankAlertParser.parse(message))
        }
    }

    @Test fun rejectsModifiedObservedShapesRatherThanGuessing() {
        listOf(realShapeDebit.replace("-13 EUR", "13 EUR"), realShapeDebit.replace("(ΧΡ)", "(ΠΡ)"),
            realShapeDebit + "\nOTP 123456", realShapeDebit + "\n" + realShapeDebit,
            realShapeDebit.replace("111.22", "invalid"), realShapeCredit.replace("1234***9876", "1234567890987654"),
            realShapeCredit.replace("ΑΓΟΡΑ", "ΑΝΑΛΗΨΗ"), realShapeCredit.replace("17.43 EUR", "17.43 USD"),
            realShapeCredit + "\nΑΚΥΡΩΘΗΚΕ").forEachIndexed { index, message ->
            assertNull("malformed structured shape $index", BankAlertParser.parse(message))
        }
    }

    @Test fun rejectsPartialNegativeOrMixedCurrencyAmountsInManualBankAlert() {
        listOf("−4,50 EUR", "- 4,50 EUR", "12 34,50 EUR", "4,50 EUR-", "XEUR 4,50",
            "EUR 4,50 56", "1234567 4,50 EUR", "4,50 EUR / CZK", "4,50 EUR 7 RUB",
            "4,50 EUR; −1,00 EUR", "EUR + 4.50", "4,50 EUR +", "EUR 4,50; 1,00 EUR-")
            .forEach { amount -> assertNull(amount, BankAlertParser.parse(purchase.replace("4,50 EUR", amount))) }
        listOf("4,50 EUR" to 450L, "EUR 4.50" to 450L,
            "1.234,50 EUR" to 123450L, "1 234,50 EUR" to 123450L)
            .forEach { (amount, cents) ->
                assertEquals(amount, cents, BankAlertParser.parse(purchase.replace("4,50 EUR", amount))?.cents)
            }
    }

    @Test fun rejectsMalformedAmbiguousSensitiveOrUnsupportedContent() {
        val invalid = listOf(
            purchase + "; 10,00 EUR", purchase.replace("4,50 EUR", "-4,50 EUR"),
            purchase.replace("EUR", "USD"), purchase.replace("26/11/2026", "31/11/2026"),
            purchase.replace("****1234", "1234567890123456"), purchase + "; OTP",
            purchase + "; https://example.invalid", purchase + "; ΑΠΟΡΡΙΦΘΗΚΕ",
            purchase.replace("****1234", ""), purchase.replace("Πειραιώς", "Other Bank"),
            purchase + "; Ανάληψη", purchase + "; 25/11/2026", purchase + "; 14:36",
            purchase.replace("4,50 EUR", "0,00 EUR"), purchase.replace("4,50 EUR", "1.02.300,50 EUR"),
            purchase + "; " + "x".repeat(1500), purchase + "; *****5678", purchase + "\u202e",
            purchase + "; ΠΙΣΤΩΤΙΚΗ", purchase + "; REFUND",
        )
        invalid.forEachIndexed { index, text ->
            assertNull("invalid synthetic case $index", BankAlertParser.parse(text))
        }
    }
}

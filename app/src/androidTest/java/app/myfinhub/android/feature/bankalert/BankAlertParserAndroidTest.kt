package app.myfinhub.android.feature.bankalert

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against Android's ICU java.util.regex implementation, not desktop Java. */
@RunWith(AndroidJUnit4::class)
class BankAlertParserAndroidTest {
    private val debit = """
        ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
        18/10/26 08:17
        ΛΟΓ/ΜΟΣ:TEST ACCOUNT
        ΠΟΣΟ=-13 EUR (ΧΡ)
        ΛΟΓ.ΥΠΟΛ=111.22
        ΔΙΑΘ.ΥΠΟΛ=100.50
        SAMPLE OWNER SHOP CITY
    """.trimIndent()
    private val credit = """
        ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ
        ΑΓΟΡΑ 18/10/2026 21:17
        ΚΑΡΤΑ: 1234***9876
        ΠΟΣΟ= 17.43 EUR
        ΑΠΟ: SAMPLE TEST SHOP
        ΧΩΡΑ: ΕΛΛΑΔΑ
    """.trimIndent()

    @Test fun copiedUnicodeWhitespaceAndStrictIncomingRemainSeparate() {
        assertEquals(1300L, requireNotNull(BankAlertParser.parseIncomingPiraeus(debit)).cents)
        assertEquals(1743L, requireNotNull(BankAlertParser.parseIncomingPiraeus(credit)).cents)
        for (separator in listOf(" ", "\t", "\u00A0", "\u202F", "\u2028")) {
            val copiedDebit = debit.replace("\n", separator).replace("SAMPLE OWNER", "SAMPLE\nOWNER")
            val copiedCredit = credit.replace("\n", separator)
            val parsedDebit = requireNotNull(BankAlertParser.parse(copiedDebit))
            assertEquals(1300L, parsedDebit.cents)
            assertEquals("SAMPLE OWNER SHOP CITY", parsedDebit.merchant)
            val parsedCredit = requireNotNull(BankAlertParser.parse(copiedCredit))
            assertEquals(1743L, parsedCredit.cents)
            assertEquals("9876", parsedCredit.lastFour)
            assertNull(BankAlertParser.parseIncomingPiraeus(copiedDebit))
            // U+2028 is already a supported strict line separator (\\R).
            if (separator != "\u2028") assertNull(BankAlertParser.parseIncomingPiraeus(copiedCredit))
            assertNull(BankAlertParser.parse(copiedDebit + " OTP 123456"))
            assertNull(BankAlertParser.parse(copiedCredit + " 20 EUR"))
        }
    }

    @Test fun incomingTransferWorksWithAndroidIcuButCollapsedTextRemainsManualOnly() {
        val text = """
            ALERT-ΕΙΣΕΡΧΟΜΕΝΟ ΕΜΒΑΣΜΑ
            14/10/25 09:42
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=18.73 EUR (ΠΙ)
            ΛΟΓ.ΥΠΟΛ=650.25
            ΔΙΑΘ.ΥΠΟΛ=612.40
        """.trimIndent()
        assertEquals(BankAlertParser.Kind.INCOMING_TRANSFER, BankAlertParser.parseIncomingPiraeus(text)?.kind)
        val copied = text.replace("\n", "\u202f")
        assertEquals(1873L, requireNotNull(BankAlertParser.parse(copied)).cents)
        assertNull(BankAlertParser.parseIncomingPiraeus(copied))
        assertNull(BankAlertParser.parse(text.replace("(ΠΙ)", "(ΧΡ)")))
        assertNull(BankAlertParser.parse(text + "\nOTP 123456"))
    }

    @Test fun genericPurchaseAndWithdrawalStillReachManualParser() {
        val purchase = requireNotNull(BankAlertParser.parse(
            "Πειραιώς; Αγορά; κάρτα ****1234; 26/11/2026 14:35; 4,50 EUR; Έμπορος: TEST COFFEE; Χώρα: GR",
        ))
        assertEquals(BankAlertParser.Kind.PURCHASE, purchase.kind)
        assertEquals(450L, purchase.cents)
        val withdrawal = requireNotNull(BankAlertParser.parse(
            "PIRAEUS; WITHDRAWAL; card XX5678; 2026-11-26 09:15; EUR 20.00; ATM: TEST ATM",
        ))
        assertEquals(BankAlertParser.Kind.WITHDRAWAL, withdrawal.kind)
        assertEquals(2000L, withdrawal.cents)
        assertNull(BankAlertParser.parse("PIRAEUS OTP 123456"))
    }
}

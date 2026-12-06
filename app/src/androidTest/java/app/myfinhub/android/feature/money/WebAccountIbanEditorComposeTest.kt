package app.myfinhub.android.feature.money

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.myfinhub.android.core.network.AccountMetadataRecord
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Real account detail: owner metadata IBAN changes require explicit validated input. */
class WebAccountIbanEditorComposeTest {
    @get:Rule val rule = createComposeRule()
    private val account = MoneyAccount(
        id="payroll", name="Μισθοδοσία", balance=230.0,
        kind="Τράπεζα", canonicalKind="bank",
    )

    @Test fun invalidIbanNeverEnablesSaveAndValidIbanEmitsOnlyExplicitAction() {
        var saved: Pair<String,String?>? = null
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=account, activityItems=emptyList(),
                onBack={}, onOpenActivity={},
                accountMetadataLoaded=true,
                amountsVisibleOverride=true,
                onSaveAccountIban={id,iban,revision ->
                    assertEquals(0L, revision)
                    saved = id to iban
                },
            )
        } }
        rule.onNodeWithText("Προσθήκη IBAN").performScrollTo().performClick()
        rule.onNodeWithText("Νέο IBAN").performTextInput("GR0000000000000000000000000")
        rule.onNodeWithText("Αποθήκευση").assertIsNotEnabled()
        assertNull(saved)
        rule.onNodeWithText("Ακύρωση").performClick()
        rule.onNodeWithText("Προσθήκη IBAN").performScrollTo().performClick()
        rule.onNodeWithText("Νέο IBAN").performTextInput("GR16 0110 1250 0000 0001 2300 695")
        rule.onNodeWithText("Αποθήκευση").performClick()
        rule.runOnIdle {
            assertEquals("payroll" to "GR1601101250000000012300695",saved)
        }
    }

    @Test fun deletingIbanIsMetadataOnlyAndRequiresExplicitSecondConfirmation() {
        var saved: Pair<String,String?>? = null
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=account, activityItems=emptyList(),
                onBack={}, onOpenActivity={},
                ibanRecord=AccountMetadataRecord(
                    "payroll", "GR1601101250000000012300695", 2, "2026-10-16T08:00:00Z"),
                accountMetadataLoaded=true,
                amountsVisibleOverride=true,
                onSaveAccountIban={id,iban,revision ->
                    assertEquals(2L, revision)
                    saved = id to iban
                },
            )
        } }
        rule.onNodeWithText("Αφαίρεση IBAN").performScrollTo().performClick()
        rule.onNodeWithText("Επιβεβαίωση αφαίρεσης IBAN").assertIsDisplayed()
        rule.runOnIdle { assertNull(saved) }
        rule.onNodeWithText("Ακύρωση").performClick()
        rule.runOnIdle { assertNull(saved) }
        rule.onNodeWithText("Αφαίρεση IBAN").performScrollTo().performClick()
        rule.onAllNodesWithText("Αφαίρεση IBAN")[1].performClick()
        rule.runOnIdle { assertEquals("payroll" to null,saved) }
    }

    @Test fun hiddenFinancialPrivacyNeverExposesIbanMutationActions() {
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=account, activityItems=emptyList(),
                onBack={}, onOpenActivity={},
                ibanRecord=AccountMetadataRecord(
                    "payroll", "GR1601101250000000012300695", 2, "2026-10-16T08:00:00Z"),
                accountMetadataLoaded=true,
                amountsVisibleOverride=false,
                onSaveAccountIban={_,_,_ -> error("Privacy-hidden write") },
            )
        } }
        assertEquals(0,rule.onAllNodesWithText("Αφαίρεση IBAN").fetchSemanticsNodes().size)
        assertEquals(0,rule.onAllNodesWithText("Αλλαγή IBAN").fetchSemanticsNodes().size)
    }

    @Test fun openIbanEditorIsDiscardedOnPrivacyRegistryAndRevisionChange() {
        val record = mutableStateOf(AccountMetadataRecord(
            "payroll", "GR1601101250000000012300695", 2, "2026-10-16T08:00:00Z"))
        val loaded = mutableStateOf(true)
        val visible = mutableStateOf(true)
        val calls = mutableListOf<Triple<String, String?, Long>>()
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=account, activityItems=emptyList(), onBack={}, onOpenActivity={},
                ibanRecord=record.value, accountMetadataLoaded=loaded.value,
                amountsVisibleOverride=visible.value,
                onSaveAccountIban={id,iban,revision -> calls += Triple(id,iban,revision)},
            )
        } }
        fun openAndEnter() {
            rule.onNodeWithText("Αλλαγή IBAN").performScrollTo().performClick()
            rule.onNodeWithText("Νέο IBAN").performTextInput("GR1601101250000000012300695")
        }
        fun assertDismissed() {
            rule.onNodeWithText("Ενημέρωση IBAN").assertDoesNotExist()
            rule.runOnIdle { assertEquals(emptyList<Triple<String,String?,Long>>(), calls) }
        }
        openAndEnter()
        rule.runOnIdle { visible.value = false }
        assertDismissed()
        rule.runOnIdle { visible.value = true }
        assertDismissed()
        openAndEnter()
        rule.runOnIdle { loaded.value = false }
        assertDismissed()
        rule.runOnIdle { loaded.value = true }
        assertDismissed()
        openAndEnter()
        rule.runOnIdle { record.value = record.value.copy(revision = 3) }
        assertDismissed()
        // Fresh editor starts empty, not with any of the discarded inputs.
        rule.onNodeWithText("Αλλαγή IBAN").performScrollTo().performClick()
        rule.onNodeWithText("Αποθήκευση").assertIsNotEnabled()
        rule.onNodeWithText("Νέο IBAN").performTextInput("GR1601101250000000012300695")
        rule.onNodeWithText("Αποθήκευση").performClick()
        rule.runOnIdle {
            assertEquals(listOf(Triple("payroll", "GR1601101250000000012300695", 3L)), calls)
        }
    }

    @Test fun removeConfirmationRequiresFreshEligibleAccountAndMetadataRevision() {
        val original = AccountMetadataRecord(
            "payroll", "GR1601101250000000012300695", 2, "2026-10-16T08:00:00Z")
        val record = mutableStateOf(original)
        val selected = mutableStateOf<MoneyAccount?>(account)
        val capability = mutableStateOf(true)
        val busy = mutableStateOf(false)
        val calls = mutableListOf<Triple<String, String?, Long>>()
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=selected.value, activityItems=emptyList(), onBack={}, onOpenActivity={},
                ibanRecord=record.value, accountMetadataLoaded=true, amountsVisibleOverride=true,
                accountMetadataSaving=busy.value,
                onSaveAccountIban=if (capability.value) {
                    { id, iban, revision -> calls += Triple(id, iban, revision) }
                } else null,
            )
        } }
        fun openRemoval() {
            rule.onNodeWithText("Αφαίρεση IBAN").performScrollTo().performClick()
            rule.onNodeWithText("Επιβεβαίωση αφαίρεσης IBAN").assertIsDisplayed()
        }
        fun assertDismissed() {
            rule.onNodeWithText("Επιβεβαίωση αφαίρεσης IBAN").assertDoesNotExist()
            rule.runOnIdle { assertEquals(emptyList<Triple<String,String?,Long>>(), calls) }
        }
        openRemoval()
        rule.runOnIdle { selected.value = account.copy(canonicalKind = "cash") }
        assertDismissed()
        rule.runOnIdle { selected.value = account }
        assertDismissed()
        openRemoval()
        rule.runOnIdle { selected.value = null }
        assertDismissed()
        rule.runOnIdle { selected.value = account }
        assertDismissed()
        openRemoval()
        rule.runOnIdle { capability.value = false }
        assertDismissed()
        rule.runOnIdle { capability.value = true }
        assertDismissed()
        openRemoval()
        rule.runOnIdle { busy.value = true }
        assertDismissed()
        rule.runOnIdle { busy.value = false }
        assertDismissed()
        openRemoval()
        rule.runOnIdle { record.value = original.copy(revision = 4) }
        assertDismissed()
        openRemoval()
        rule.onAllNodesWithText("Αφαίρεση IBAN")[1].performClick()
        rule.runOnIdle { assertEquals(listOf(Triple("payroll", null, 4L)), calls) }
    }

    @Test fun noOwnerMetadataOrHiddenFinancialPrivacySuppressesEditor() {
        rule.setContent { MyFinHubTheme {
            CanonicalAccountDetailScreen(
                account=account, activityItems=emptyList(),
                onBack={}, onOpenActivity={},
                accountMetadataLoaded=false,
                onSaveAccountIban={_,_,_ -> error("Unauthorized write") },
            )
        } }
        assertEquals(0,rule.onAllNodesWithText("Προσθήκη IBAN").fetchSemanticsNodes().size)
    }
}

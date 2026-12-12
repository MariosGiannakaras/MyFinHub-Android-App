package app.myfinhub.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Rule
import org.junit.Test

class ActivityQuickEntryTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ProductTestActivity>()

    @Test
    fun activity_supportsDetailBackAndFullTransactionEntryNavigation() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithText("Αναζήτηση κινήσεων", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNode(hasText("Σούπερ μάρκετ") and hasClickAction()).performClick()

        val compactDetail = runCatching {
            composeRule.onNodeWithContentDescription("Πίσω").fetchSemanticsNode()
        }.isSuccess
        if (compactDetail) {
            composeRule.onNodeWithText("Λεπτομέρειες κίνησης").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Πίσω").performClick()
            composeRule.onNodeWithText("Αναζήτηση κινήσεων", useUnmergedTree = true).assertIsDisplayed()
        } else {
            composeRule.onNodeWithText("Σημείωση").assertIsDisplayed()
            composeRule.onNodeWithText("Αναζήτηση κινήσεων", useUnmergedTree = true).assertIsDisplayed()
        }

        composeRule.onNodeWithTag("activity_header_new_entry").performClick()
        composeRule.onNodeWithText("Ποσό εξόδου").assertIsDisplayed()
        composeRule.onNodeWithText("Περισσότεροι τύποι").assertIsDisplayed()
        // Check the transfer journey independently of the calendar/IME animation.
        // The shared date field is verified in DateEntryFieldTest and in its own
        // integration test below.
        composeRule.onNodeWithText("Μεταφορά").performScrollTo().performClick()
        composeRule.onNodeWithText("Ποσό μεταφοράς").assertIsDisplayed()
        // Fields are in a scrollable form; the destination can start offscreen
        // after navigating through the date input on compact emulator viewports.
        composeRule.onNodeWithText("Από λογαριασμό").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Προς λογαριασμό").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "Η εσωτερική μεταφορά αλλάζει υπόλοιπα, όχι έσοδα ή έξοδα.",
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun quickEntryActualImeKeepsSaveVisibleAndDraftSurvivesDismissal() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithTag("activity_header_new_entry").performClick()
        val amount = composeRule.onNodeWithTag("quick_entry_amount")
        val launcherRecovery = HostedLauncherAnrRecovery()
        // Wait for the real host window before touching the actual editable field.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val focused = composeRule.runOnIdle { composeRule.activity.window.decorView.hasWindowFocus() }
            if (!focused) launcherRecovery.recoverIfBlocking(composeRule.activity)
            focused
        }
        amount.performScrollTo().assertIsDisplayed().performTouchInput { click() }
        amount.assertIsFocused()
        fun requestIme() = composeRule.runOnIdle {
            val window = composeRule.activity.window
            if (window.decorView.hasWindowFocus()) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.ime())
            }
        }
        requestIme()
        val retryAt = android.os.SystemClock.elapsedRealtime() + 1_000L
        var requestedAgain = false
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val (visible, focused) = composeRule.runOnIdle {
                val decor = composeRule.activity.window.decorView
                (ViewCompat.getRootWindowInsets(decor)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == true) to decor.hasWindowFocus()
            }
            if (!visible) {
                if (!focused) launcherRecovery.recoverIfBlocking(composeRule.activity)
                else if (!requestedAgain && android.os.SystemClock.elapsedRealtime() >= retryAt) {
                    requestedAgain = true
                    requestIme()
                }
            }
            visible
        }
        amount.performTextReplacement("12,34")
        composeRule.onNodeWithText("Καταχώριση").assertIsDisplayed()
        composeRule.runOnIdle {
            val window = composeRule.activity.window
            composeRule.activity.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(window, window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.runOnIdle {
                ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
        }
        amount.performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasText("12,34") and androidx.compose.ui.test.hasSetTextAction()).assertIsDisplayed()
        composeRule.onNodeWithTag("quick_entry_date_picker").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Καταχώριση").assertIsDisplayed()
    }

    @Test
    fun activityDatePicker_opensAndCancelsWithoutChangingQuickEntryKind() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithTag("activity_header_new_entry").performClick()
        composeRule.onNodeWithText("Ποσό εξόδου").assertIsDisplayed()

        // The amount editor auto-focuses, so the IME can obscure the date
        // control on a compact emulator. Do not use Espresso.closeSoftKeyboard():
        // its root-focus lookup can time out during the IME transition.
        // Clear the Android focus and request IME dismissal on the UI thread
        // without changing production auto-focus or skipping hit-target checks.
        composeRule.runOnIdle {
            val focusedView = composeRule.activity.currentFocus
            focusedView?.clearFocus()
            val token = focusedView?.windowToken
                ?: composeRule.activity.window.decorView.windowToken
            val inputManager = composeRule.activity.getSystemService(
                android.content.Context.INPUT_METHOD_SERVICE,
            ) as android.view.inputmethod.InputMethodManager
            inputManager.hideSoftInputFromWindow(token, 0)
        }
        composeRule.onNodeWithTag("quick_entry_date_picker").performScrollTo()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("quick_entry_date_picker").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag("quick_entry_date_picker").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithText("Επιλογή ημερομηνίας").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithText("Ακύρωση").performClick()
        composeRule.onNodeWithText("Ποσό εξόδου").assertIsDisplayed()
    }

    @Test
    fun splitEditor_exposesAccountingPartsInsteadOfPeopleCount() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithTag("activity_header_new_entry").performClick()

        composeRule.onNodeWithText("Περισσότεροι τύποι").performClick()
        composeRule.onNodeWithTag("quick_entry_kind_list")
            .performScrollToNode(hasText("Σύνθετη αγορά"))
        composeRule.onNodeWithText("Σύνθετη αγορά").performClick()

        // The total is derived and cannot be edited independently.
        composeRule.onNodeWithTag("quick_entry_amount").assertDoesNotExist()
        // Verify the accessible total label and actual accounting-part editor.
        composeRule.onNodeWithText("Συνολικό ποσό")
            .performScrollTo().assertIsDisplayed()
        // Dismiss any remaining IME from the previous entry kind before
        // navigating to the accounting parts; wait for actual window insets.
        composeRule.runOnIdle {
            val window = composeRule.activity.window
            composeRule.activity.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(window, window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.runOnIdle {
                ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
        }

        // Match a user's scroll to each control, retaining visibility assertions.
        composeRule.onNodeWithText("Κατανομή ποσού").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ποσό μέρους 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Προσθήκη μέρους")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun systemAndToolbarBackUseIdenticalDiscardActionsForAnUnsavedDraft() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithTag("activity_header_new_entry").performClick()
        composeRule.onNodeWithText("Έσοδο").performClick()
        // Exercise the Activity's registered system Back callback directly.
        // Espresso root-focus lookup can time out during IME transitions on
        // hosted emulators (observed in PR #499), independently of BackHandler.
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertIsDisplayed()
        composeRule.onNodeWithText("Παραμονή στην επεξεργασία").performClick()
        composeRule.onNodeWithText("Ποσό εσόδου").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Πίσω").performClick()
        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertIsDisplayed()
        composeRule.onNodeWithText("Απόρριψη αλλαγών").performClick()
        composeRule.onNodeWithText("Αναζήτηση κινήσεων", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun dirtyTransactionDraft_requiresExplicitDiscardOnBack() {
        composeRule.onNodeWithText("Κινήσεις").performClick()
        composeRule.onNodeWithTag("activity_header_new_entry").performClick()

        composeRule.onNodeWithText("Έσοδο").performClick()
        composeRule.onNodeWithContentDescription("Πίσω").performClick()

        composeRule.onNodeWithText("Απόρριψη νέας κίνησης;").assertIsDisplayed()
        composeRule.onNodeWithText("Παραμονή στην επεξεργασία").assertIsDisplayed()
        composeRule.onNodeWithText("Απόρριψη αλλαγών").assertIsDisplayed()
    }
}

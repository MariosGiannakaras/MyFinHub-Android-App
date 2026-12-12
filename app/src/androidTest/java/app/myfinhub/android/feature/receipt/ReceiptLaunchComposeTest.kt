package app.myfinhub.android.feature.receipt

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import androidx.test.platform.app.InstrumentationRegistry
import app.myfinhub.android.AuthTestActivity
import app.myfinhub.android.HostedLauncherAnrRecovery
import app.myfinhub.android.app.MyFinHubAppContent
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.security.PinAttemptStatus
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.auth.AuthShellUiState
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.quickentry.ProductionQuickEntryScreen
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.bankalert.BankMerchantAliasStore
import app.myfinhub.android.feature.bankalert.BankSmsInboxStore
import app.myfinhub.android.feature.utilities.AmountVisibilityPreference
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercise the production host's actual registered ActivityResult launchers in a
 * FragmentActivity, not a fake LocalReceiptImportController. Intercept only the
 * external activity boundary; no camera, user photo, or finance data is accessed.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptLaunchComposeTest {
    @get:Rule(order = 0) val cameraPermission = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    @get:Rule(order = 1) val composeRule = createAndroidComposeRule<AuthTestActivity>()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val launcherRecovery = HostedLauncherAnrRecovery()

    private fun showHost(copyBeforeOpening: (() -> Unit)? = null) {
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "test-owner", AssuranceLevel.AAL2)
        val showReceiptHost = mutableStateOf(copyBeforeOpening == null)
        val copied = mutableStateOf(false)
        composeRule.setContent {
            MyFinHubTheme {
                if (!showReceiptHost.value) {
                    // Simulate the user's visible copy action before opening
                    // the app's autofocus/IME. No clipboard access override.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (!copied.value) Button(
                            onClick = {
                                requireNotNull(copyBeforeOpening).invoke()
                                copied.value = true
                            },
                            modifier = Modifier.testTag("test_copy_before_receipt"),
                        ) { Text("Αντιγραφή SMS") }
                        else Button(
                            onClick = { showReceiptHost.value = true },
                            modifier = Modifier.testTag("test_open_after_copy"),
                        ) { Text("Άνοιγμα εφαρμογής") }
                    }
                } else {
                    ReceiptImportHost(
                        auth = AuthShellUiState.Ready(owner),
                        authorized = true,
                        activityItems = emptyList(),
                        currentOwnerMayEdit = { it == owner.userId },
                    ) {
                        ProductionQuickEntryScreen(QuickEntryUiState(), {}, {})
                    }
                }
            }
        }
        composeRule.waitForIdle()
        if (copyBeforeOpening != null) {
            composeRule.onNodeWithTag("test_copy_before_receipt").assertIsDisplayed()
                .performTouchInput { click() }
            // The clipboard overlay may temporarily own focus. This button is
            // test-only navigation within the same activity, not the production
            // paste action. Advance that visible harness callback directly;
            // the real SMS dialog still must acquire app-window focus, read the
            // exact Android clipboard content and accept a genuine touch paste.
            // Never fabricate focus, grant clipboard access, or fake the read.
            composeRule.onNodeWithTag("test_open_after_copy").assertIsDisplayed()
                .performClick()
            composeRule.onNodeWithTag("quick_entry_receipt").assertExists()
        }
    }

    @Test
    fun receiptChooserKeepsAllImportAndManagementActionsReachable() {
        showHost()
        composeRule.onNodeWithTag("quick_entry_receipt").performScrollTo().performClick()
        composeRule.onNodeWithText("Εισαγωγή απόδειξης ή SMS").assertIsDisplayed()
        listOf(
            "receipt_scan_qr",
            "receipt_camera",
            "receipt_gallery",
            "receipt_open_inbox",
            "bank_sms_inbox",
            "bank_alert_aliases",
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertIsEnabled()
        }
        composeRule.onNodeWithText("Ακύρωση").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Εισαγωγή απόδειξης ή SMS").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_entry_receipt").assertExists()
    }

    private fun startReceipt(tag: String) {
        composeRule.onNodeWithTag("quick_entry_receipt").performScrollTo().performClick()
        if (tag == "bank_alert_import") {
            composeRule.onNodeWithTag("bank_sms_inbox").performScrollTo().performClick()
            // The redesigned inbox keeps the manual fallback fixed, outside the scrolling list.
            composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
        } else composeRule.onNodeWithTag(tag).performScrollTo().performClick()
    }

    /**
     * Follow the matching semantics node to its backing Android View and enclosing
     * Compose dialog. Other attached windows (including a departing inbox) must not
     * prevent selecting this exact SMS window. Clipboard permission is checked
     * by Android for the foreground application, not for one particular decor
     * view. Require real focus in an attached app-owned window and subsequently
     * require an actual system clipboard read; never grant access or fake a paste.
     */
    @androidx.annotation.RequiresApi(29)
    private fun awaitSmsDialogWindow(tag: String, requireFocus: Boolean): android.view.Window {
        var matched: android.view.Window? = null
        var observation = "no matching semantics node"
        try {
            composeRule.waitUntil(timeoutMillis = if (requireFocus) 20_000 else 10_000) {
                val nodes = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes()
                val node = nodes.singleOrNull()
                if (node == null) {
                    observation = "matching nodes: ${nodes.size}"
                    return@waitUntil false
                }
                matched = composeRule.runOnIdle {
                    val rootView = (node.root as? androidx.compose.ui.platform.ViewRootForTest)?.view
                    if (rootView == null || !rootView.isAttachedToWindow || !rootView.isShown) {
                        observation = "matching Compose root not attached/shown"
                        return@runOnIdle null
                    }
                    var parent: android.view.View? = rootView
                    while (parent != null && parent !is androidx.compose.ui.window.DialogWindowProvider) {
                        parent = parent.parent as? android.view.View
                    }
                    val window = (parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                    if (window == null || !window.decorView.isAttachedToWindow || !window.decorView.isShown) {
                        observation = "matching dialog not attached/shown"
                        return@runOnIdle null
                    }
                    val hostDecor = composeRule.activity.window.decorView
                    val dialogFocused = window.decorView.hasWindowFocus() || rootView.hasWindowFocus()
                    val hostFocused = hostDecor.isAttachedToWindow && hostDecor.isShown && hostDecor.hasWindowFocus()
                    if (requireFocus && !dialogFocused && !hostFocused) {
                        observation = "matching dialog and activity attached but neither focused; " +
                            "dialogFlags=${window.attributes.flags}, hostShown=${hostDecor.isShown}"
                        return@runOnIdle null
                    }
                    window
                }
                if (matched == null && requireFocus) {
                    launcherRecovery.recoverIfBlocking(composeRule.activity)
                }
                matched != null
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            // The synthetic hosted test has failed intermittently while both
            // windows are attached. Capture only OS focus owners and lock/power
            // state; never log clipboard text, view hierarchy or financial data.
            val focusOwners = runCatching {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("dumpsys window displays")
                ).bufferedReader().useLines { lines ->
                    lines.map(String::trim).filter {
                        it.startsWith("mCurrentFocus=") || it.startsWith("mFocusedApp=")
                    }.take(8).joinToString(" | ")
                }
            }.getOrDefault("focus-owner diagnostics unavailable")
            val power = composeRule.activity.getSystemService(android.os.PowerManager::class.java)
            val keyguard = composeRule.activity.getSystemService(android.app.KeyguardManager::class.java)
            throw AssertionError("SMS dialog $tag did not become ready: $observation; " +
                "interactive=${power?.isInteractive}, keyguardLocked=${keyguard?.isKeyguardLocked}; $focusOwners", timeout)
        }
        return requireNotNull(matched)
    }

    @Test
    fun manualBankTextCancelReturnsToInboxWithoutRetainingText() {
        showHost()
        startReceipt("bank_alert_import")
        composeRule.onNodeWithTag("bank_alert_text").performTextReplacement("SYNTHETIC SMS")
        composeRule.onNodeWithText("Ακύρωση").performClick()
        composeRule.onNodeWithTag("bank_alert_text").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_alert_import").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bank_alert_text").assertExists()
        composeRule.onNodeWithText("SYNTHETIC SMS", substring = true).assertDoesNotExist()
    }

    @Test
    fun userClipboardPasteAcceptsFlattenedBankTextAndAllowsNonSecretScreenshots() {
        val message = "ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ 18/10/26 08:17 ΛΟΓ/ΜΟΣ:TEST ACCOUNT " +
            "ΠΟΣΟ=-13 EUR (ΧΡ) ΛΟΓ.ΥΠΟΛ=111.22 ΔΙΑΘ.ΥΠΟΛ=100.50 SAMPLE OWNER SHOP CITY"
        val clipboard = requireNotNull(composeRule.activity.getSystemService(android.content.ClipboardManager::class.java))
        try {
            // Stage a real system copy on a separate, visible test surface
            // before the Quick Entry Amount field can acquire IME focus.
            showHost(copyBeforeOpening = {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("test", message))
            })
            startReceipt("bank_alert_import")
            // The matching Compose root can be attached before Android finishes
            // the inbox-to-manual window handoff. Activate the visible dialog
            // with a real touch on its title, without typing or opening the IME.
            composeRule.onNodeWithText("Τραπεζικό SMS").assertIsDisplayed().performTouchInput { click() }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                awaitSmsDialogWindow("bank_alert_text", requireFocus = true)
            }
            // Verify actual Android clipboard readability AFTER the handoff.
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.runOnIdle {
                    clipboard.primaryClip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString() == message
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                awaitSmsDialogWindow("bank_alert_text", requireFocus = true)
            }
            composeRule.onNodeWithTag("bank_alert_paste").assertIsEnabled().performTouchInput { click() }
            composeRule.onNodeWithTag("bank_alert_text").assertTextContains(message)
            composeRule.onNodeWithTag("bank_alert_parse").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("receipt_review_amount").performScrollTo().assertTextContains("13.00")
            composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
        } finally {
            composeRule.runOnIdle {
                if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                else clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
            }
        }
    }

    @Test
    fun manualSmsDialogInheritsHostScreenshotProtection() {
        showHost()
        fun assertDialogSecure(tag: String, expected: Boolean) {
            composeRule.onNodeWithTag(tag).assertExists()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val window = awaitSmsDialogWindow(tag, requireFocus = false)
                composeRule.runOnIdle {
                    val flags = (window.decorView.layoutParams as android.view.WindowManager.LayoutParams).flags
                    assertEquals(expected, flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                return
            }
            composeRule.waitForIdle()
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot())
                .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .check { view, error ->
                    if (error != null) throw error
                    val flags = (requireNotNull(view).rootView.layoutParams as android.view.WindowManager.LayoutParams).flags
                    assertEquals(expected, flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
        }
        startReceipt("bank_alert_import")
        assertDialogSecure("bank_alert_text", false)
        composeRule.onNodeWithText("Ακύρωση").performClick()
        composeRule.onNodeWithTag("bank_alert_text").assertDoesNotExist()
        assertDialogSecure("bank_alert_import", false) // bank inbox
        composeRule.runOnIdle {
            composeRule.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        try {
            composeRule.onNodeWithTag("bank_alert_import").performClick()
            assertDialogSecure("bank_alert_text", true)
        } finally {
            composeRule.runOnIdle {
                composeRule.activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    @Test
    fun userSelectedBankTextReachesReviewAndRequiresExplicitDebitConfirmation() {
        showHost()
        startReceipt("bank_alert_import")
        composeRule.onNodeWithTag("bank_alert_text").performTextReplacement("PIRAEUS OTP 123456")
        composeRule.onNodeWithTag("bank_alert_parse").performClick()
        composeRule.onNodeWithTag("bank_alert_rejected").assertIsDisplayed()
        composeRule.onNodeWithTag("bank_alert_text").performTextReplacement(
            "Πειραιώς; Αγορά; κάρτα ****1234; 26/11/2026 14:35; 4,50 EUR; Έμπορος: TEST COFFEE; Χώρα: GR",
        )
        composeRule.onNodeWithTag("bank_alert_parse").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("bank_alert_summary").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_review_amount").performScrollTo().assertTextContains("4.50")
        composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
        val label = "Επιβεβαιώνω ότι ολοκληρώθηκε με χρεωστική κάρτα"
        composeRule.onNodeWithTag("bank_alert_confirmation").performScrollTo()
            .assertTextContains(label).assertIsOff()
        // The text and checkbox share one semantic node; tapping the label confirms it.
        composeRule.onNodeWithText(label).performClick()
        composeRule.onNodeWithTag("bank_alert_confirmation").assertIsOn()
        composeRule.onNodeWithTag("receipt_review_apply").assertIsEnabled()
        composeRule.onNodeWithText(label).performClick()
        composeRule.onNodeWithTag("bank_alert_confirmation").assertIsOff()
        composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
    }

    @Test
    fun incomingTransferPasteKeepsCorrectableTextAndRequiresExternalIncomeConfirmation() {
        showHost()
        startReceipt("bank_alert_import")
        val message = """
            ALERT-ΕΙΣΕΡΧΟΜΕΝΟ ΕΜΒΑΣΜΑ
            14/10/25 09:42
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=18.73 EUR (ΠΙ)
            ΛΟΓ.ΥΠΟΛ=650.25
            ΔΙΑΘ.ΥΠΟΛ=612.40
        """.trimIndent()
        val malformed = message.replace("18.73", "invalid")
        composeRule.onNodeWithTag("bank_alert_text").performTextReplacement(malformed)
        composeRule.onNodeWithTag("bank_alert_parse").performClick()
        composeRule.onNodeWithTag("bank_alert_rejected").assertExists()
        composeRule.onNodeWithTag("bank_alert_text").assertTextContains(malformed)
        composeRule.onNodeWithTag("bank_alert_text").performTextReplacement(message)
        composeRule.onNodeWithTag("bank_alert_parse").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("bank_alert_summary").performScrollTo().assertIsDisplayed()
            .assertTextContains("Εισερχόμενο έμβασμα", substring = true)
        composeRule.onNodeWithTag("receipt_review_amount").performScrollTo().assertTextContains("18.73")
        composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_alert_confirmation").performScrollTo()
            .assertTextContains("Επιβεβαιώνω ότι πρόκειται για εξωτερικό έσοδο, όχι μεταφορά μεταξύ δικών μου λογαριασμών")
            .assertIsOff().performClick()
        composeRule.onNodeWithTag("receipt_review_apply").assertIsEnabled()
        composeRule.onNodeWithTag("bank_alert_save_alias").assertDoesNotExist()
    }

    @Test
    fun localMerchantNicknameIsSavedExplicitlyAndPrefillsTheNextObservedSms() {
        val store = BankMerchantAliasStore(instrumentation.targetContext)
        val descriptor = "SYNTHETIC ALIAS SHOP"
        val message = """
            ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
            18/10/26 08:17
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=-13 EUR (ΧΡ)
            ΛΟΓ.ΥΠΟΛ=111.22
            ΔΙΑΘ.ΥΠΟΛ=100.50
            $descriptor
        """.trimIndent()
        runBlocking { store.remove("test-owner", descriptor) }
        try {
            showHost()
            fun paste() {
                startReceipt("bank_alert_import")
                composeRule.onNodeWithTag("bank_alert_text").performTextReplacement(message)
                composeRule.onNodeWithTag("bank_alert_parse").performClick()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithTag("receipt_review_merchant").fetchSemanticsNodes().isNotEmpty()
                }
            }
            paste()
            composeRule.onNodeWithTag("receipt_review_merchant").performScrollTo().assertTextContains(descriptor)
                .performTextReplacement("My example store")
            composeRule.onNodeWithTag("bank_alert_save_alias").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_alert_alias_status").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("bank_alert_alias_status").performScrollTo().assertTextContains("Αποθηκεύτηκε μόνο στη συσκευή.")
            composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
            composeRule.onNodeWithTag("receipt_review_cancel").performClick()
            paste()
            composeRule.onNodeWithTag("receipt_review_merchant").performScrollTo().assertTextContains("My example store")
            composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
        } finally { runBlocking { store.remove("test-owner", descriptor) } }
    }

    @Test
    fun directAliasDirectorySavesAndReopensDeviceOnlyNickname() {
        val store = BankMerchantAliasStore(instrumentation.targetContext)
        val descriptor = "SYNTHETIC DIRECTORY SHOP"
        val nickname = "My test nickname"
        runBlocking { store.remove("test-owner", descriptor) }
        try {
            showHost()
            startReceipt("bank_alert_aliases")
            composeRule.onNodeWithTag("bank_alias_original").performScrollTo().performTextReplacement(descriptor)
            composeRule.onNodeWithTag("bank_alias_nickname").performScrollTo().performTextReplacement(nickname)
            composeRule.waitUntil(timeoutMillis = 10_000) {
                runCatching { composeRule.onNodeWithTag("bank_alias_save").assertIsEnabled() }.isSuccess
            }
            composeRule.onNodeWithTag("bank_alias_save").performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_alias_status").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("bank_alias_status").performScrollTo().assertTextContains("Αποθηκεύτηκε μόνο στη συσκευή.")
            composeRule.onNodeWithText("Κλείσιμο").performClick()
            composeRule.onNodeWithTag("bank_alert_aliases").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                runCatching { composeRule.onNodeWithText(nickname).assertExists() }.isSuccess
            }
            composeRule.onNodeWithText(nickname).performScrollTo().assertIsDisplayed()
            assertEquals(nickname, runBlocking { store.list("test-owner") }.single { it.bankName == descriptor }.nickname)
        } finally { runBlocking { store.remove("test-owner", descriptor) } }
    }

    @Test
    fun automaticInboxOpensAfterNotificationAndCancellationKeepsPending() {
        val store = BankSmsInboxStore(instrumentation.targetContext)
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "sms-test-owner", AssuranceLevel.AAL2)
        val message = """
            ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
            18/10/26 08:17
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=-13 EUR (ΧΡ)
            ΛΟΓ.ΥΠΟΛ=111.22
            ΔΙΑΘ.ΥΠΟΛ=100.50
            SYNTHETIC SMS STORE
        """.trimIndent()
        val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Locked(owner, false, PinAttemptStatus(true, 5)))
        val requested = mutableStateOf(true)
        store.enable(owner.userId)
        assertTrue(store.receive(requireNotNull(store.captureConsent()), "Piraeus", System.currentTimeMillis(), message))
        val row = store.list(owner.userId).first()
        val originalVisibility = AmountVisibilityPreference.read(instrumentation.targetContext)
        try {
            AmountVisibilityPreference.write(instrumentation.targetContext, false)
            composeRule.setContent {
                MyFinHubTheme {
                    ReceiptImportHost(auth.value, auth.value is AuthShellUiState.Ready, emptyList(),
                        { it == owner.userId && auth.value is AuthShellUiState.Ready }, bankInboxRequested = requested.value,
                        onBankInboxOpened = { requested.value = false }) {
                        ProductionQuickEntryScreen(QuickEntryUiState(), {}, {})
                    }
                }
            }
            composeRule.onNodeWithTag("bank_sms_capture_status").assertDoesNotExist()
            composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
            val tag = "bank_sms_review_${row.id}"
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            // The default inbox shows review work, not the long permission configuration.
            composeRule.onNodeWithTag("bank_sms_enable_recovery").assertDoesNotExist()
            composeRule.onNodeWithTag("bank_sms_configuration_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
            composeRule.onNodeWithTag("bank_sms_background_restricted").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("bank_sms_background_app_settings").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("bank_sms_configuration_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("•••• €", substring = true).assertExists()
            composeRule.onNodeWithText("13.00 €", substring = true).assertDoesNotExist()
            composeRule.runOnIdle { AmountVisibilityPreference.write(instrumentation.targetContext, true) }
            composeRule.onNodeWithText("13.00 €", substring = true).assertExists()
            composeRule.runOnIdle { AmountVisibilityPreference.write(instrumentation.targetContext, false) }
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("receipt_review_amount").performScrollTo().assertTextContains("13.00")
            composeRule.onNodeWithTag("receipt_review_apply").assertIsNotEnabled()
            composeRule.onNodeWithTag("receipt_review_cancel").performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(store.list(owner.userId).any { it.id == row.id })
        } finally {
            AmountVisibilityPreference.write(instrumentation.targetContext, originalVisibility)
            store.discard(owner.userId, row.id)
            store.disable()
        }
    }

    @Test
    fun inboxReservesAnUnsavedDraftAndRechecksDiscardAtConfirmation() {
        val store = BankSmsInboxStore(instrumentation.targetContext)
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE,
            "sms-draft-${java.util.UUID.randomUUID()}", AssuranceLevel.AAL2)
        val message = """
            ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
            18/10/26 08:17
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=-13 EUR (ΧΡ)
            ΛΟΓ.ΥΠΟΛ=111.22
            ΔΙΑΘ.ΥΠΟΛ=100.50
            SYNTHETIC SMS STORE
        """.trimIndent()
        try {
            assertTrue(store.enable(owner.userId))
            val consent = requireNotNull(store.captureConsent())
            val now = System.currentTimeMillis()
            assertTrue(store.receive(consent, "Piraeus", now, message))
            val draft = store.list(owner.userId).single()
            assertTrue(store.receive(consent, "Piraeus", now + 1, message))
            val other = store.list(owner.userId).single { it.id != draft.id }
            val activeDraft = mutableStateOf<String?>(draft.id)
            val recorded = mutableStateOf(emptySet<String>())
            val liveBlocked = mutableStateOf<String?>(null)
            val requested = mutableStateOf(true)
            composeRule.setContent {
                MyFinHubTheme {
                    ReceiptImportHost(
                        auth = AuthShellUiState.Ready(owner),
                        authorized = true,
                        activityItems = emptyList(),
                        currentOwnerMayEdit = { it == owner.userId },
                        bankInboxRequested = requested.value,
                        onBankInboxOpened = { requested.value = false },
                        existingBankEventIds = recorded.value,
                        activeBankDraftId = activeDraft.value,
                        currentBankSmsMayHandle = { it.id != liveBlocked.value },
                    ) { Text("Synthetic quick entry") }
                }
            }
            val editingTag = "bank_sms_editing_${draft.id}"
            val draftReview = "bank_sms_review_${draft.id}"
            val draftDiscard = "bank_sms_discard_${draft.id}"
            val otherReview = "bank_sms_review_${other.id}"
            val otherDiscard = "bank_sms_discard_${other.id}"
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag(editingTag).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(editingTag).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag(draftReview).assertDoesNotExist()
            composeRule.onNodeWithTag(draftDiscard).assertDoesNotExist()
            composeRule.onNodeWithTag(otherReview).performScrollTo().assertIsEnabled()
            composeRule.onNodeWithTag(otherDiscard).performScrollTo().performClick()
            // A live authority change after the confirmation opened must not remove the row.
            composeRule.runOnIdle { liveBlocked.value = other.id }
            composeRule.onNodeWithTag("bank_sms_confirm_discard").assertIsNotEnabled()
            assertTrue(store.list(owner.userId).any { it.id == other.id })
            composeRule.runOnIdle { liveBlocked.value = null }
            composeRule.onNodeWithTag("bank_sms_confirm_discard").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag(otherReview).fetchSemanticsNodes().isEmpty() &&
                    store.list(owner.userId).none { it.id == other.id }
            }
            composeRule.onNodeWithTag(otherDiscard).assertDoesNotExist()
            assertTrue(store.list(owner.userId).any { it.id == draft.id })
            // Durable deduplication survives discard; a recovery/replay cannot re-admit it.
            assertTrue(!store.receive(consent, "Piraeus", now + 1, message))
            composeRule.runOnIdle { activeDraft.value = null }
            composeRule.onNodeWithTag(draftReview).performScrollTo().assertIsEnabled()
            composeRule.onNodeWithTag(draftDiscard).performScrollTo().performClick()
            // If canonical save/queue state arrives now, the still-open confirm is revoked.
            composeRule.runOnIdle { recorded.value = setOf(draft.eventId) }
            composeRule.onNodeWithTag("bank_sms_confirm_discard").assertIsNotEnabled()
            assertTrue(store.list(owner.userId).any { it.id == draft.id })
            composeRule.onNodeWithText("Ακύρωση").performClick()
            composeRule.onNodeWithTag(draftDiscard).assertDoesNotExist()
            composeRule.runOnIdle { recorded.value = emptySet() }
            composeRule.onNodeWithTag(draftReview).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
            }
            // A row removed after review was opened must not become a saveable prefill.
            store.discard(owner.userId, draft.id)
            composeRule.onNodeWithTag("bank_alert_confirmation").performScrollTo().performClick()
            composeRule.onNodeWithTag("receipt_review_apply").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_sms_capture_status").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("receipt_review_apply").assertDoesNotExist()
            composeRule.onNodeWithTag(draftReview).assertDoesNotExist()
        } finally {
            store.list(owner.userId).forEach { store.discard(owner.userId, it.id) }
            store.disable()
        }
    }

    @Test
    fun finalBankHandoffRejectsRemovedOrRecordedRowsAndClearsReviewOnLock() {
        val store = BankSmsInboxStore(instrumentation.targetContext)
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE,
            "sms-final-handoff-${java.util.UUID.randomUUID()}", AssuranceLevel.AAL2)
        val message = """
            ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ
            18/10/26 08:17
            ΛΟΓ/ΜΟΣ:TEST ACCOUNT
            ΠΟΣΟ=-13 EUR (ΧΡ)
            ΛΟΓ.ΥΠΟΛ=111.22
            ΔΙΑΘ.ΥΠΟΛ=100.50
            SYNTHETIC SMS STORE
        """.trimIndent()
        try {
            assertTrue(store.enable(owner.userId))
            val consent = requireNotNull(store.captureConsent())
            val now = System.currentTimeMillis()
            repeat(3) { assertTrue(store.receive(consent, "Piraeus", now + it, message)) }
            val (removed, recorded, valid) = store.list(owner.userId)
            val original = reduceQuickEntry(
                reduceQuickEntry(QuickEntryUiState(), QuickEntryAction.AmountChanged("7.20")),
                QuickEntryAction.NoteChanged("Original draft"),
            )
            val entry = mutableStateOf(original)
            val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(owner))
            val requested = mutableStateOf(true)
            val existing = mutableStateOf(emptySet<String>())
            composeRule.setContent {
                MyFinHubTheme {
                    ReceiptImportHost(
                        auth = auth.value,
                        authorized = auth.value is AuthShellUiState.Ready,
                        activityItems = emptyList(),
                        currentOwnerMayEdit = { it == owner.userId && auth.value is AuthShellUiState.Ready },
                        bankInboxRequested = requested.value,
                        onBankInboxOpened = { requested.value = false },
                        existingBankEventIds = existing.value,
                        activeBankDraftId = entry.value.activeBankSmsDraftId,
                    ) {
                        MyFinHubAppContent(
                            homeState = syntheticHomeUiState(),
                            onHomeAction = {},
                            quickEntryState = entry.value,
                            onQuickEntryAction = { entry.value = reduceQuickEntry(entry.value, it) },
                        )
                    }
                }
            }

            val replaceTitle = "Αντικατάσταση καταχώρισης;"
            fun review(id: String) {
                val tag = "bank_sms_review_$id"
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithTag(tag).performScrollTo().performClick()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithTag("bank_alert_summary").fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithTag("bank_alert_confirmation").performScrollTo().performClick()
                composeRule.onNodeWithTag("receipt_review_apply").assertIsEnabled().performClick()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    runCatching { composeRule.onNodeWithText(replaceTitle).assertExists() }.isSuccess
                }
            }
            fun assertOriginal() {
                composeRule.runOnIdle { assertEquals(original, entry.value) }
            }
            fun replaceAndAwaitInbox() {
                composeRule.onNodeWithText("Αντικατάσταση").performClick()
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodesWithTag("bank_sms_capture_status").fetchSemanticsNodes().isNotEmpty()
                }
                assertOriginal()
            }

            // The first queue read has already completed when the replacement dialog is visible.
            review(removed.id)
            store.discard(owner.userId, removed.id)
            replaceAndAwaitInbox()
            composeRule.onNodeWithTag("bank_sms_review_${removed.id}").assertDoesNotExist()

            // A canonical event can arrive while the user is deciding, even if the row is still on disk.
            review(recorded.id)
            composeRule.runOnIdle { existing.value = setOf(recorded.eventId) }
            replaceAndAwaitInbox()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("bank_sms_review_${valid.id}").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Έχει ήδη καταχωριστεί ή περιμένει συγχρονισμό.").assertExists()
            composeRule.onNodeWithTag("bank_sms_review_${recorded.id}").assertDoesNotExist()

            // Locking discards the staged review, not the queue or original unsaved draft.
            review(valid.id)
            composeRule.runOnIdle {
                auth.value = AuthShellUiState.Locked(owner, false, PinAttemptStatus(true, 5))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(replaceTitle).assertDoesNotExist()
            composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(replaceTitle).assertDoesNotExist()
            assertOriginal()
            assertTrue(store.list(owner.userId).any { it.id == valid.id })

            // A fresh explicit review still works normally and keeps the stable event identity.
            composeRule.runOnIdle { requested.value = true }
            review(valid.id)
            composeRule.onNodeWithText("Αντικατάσταση").performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                entry.value.bankSmsInboxId == valid.id
            }
            composeRule.runOnIdle {
                assertEquals("13.00", entry.value.amountText)
                assertTrue(!entry.value.persisted)
            }
            assertTrue(store.list(owner.userId).any { it.id == valid.id })
        } finally {
            store.list(owner.userId).forEach { store.discard(owner.userId, it.id) }
            store.disable()
        }
    }

    @Test
    fun cameraActuallyReachesExternalLaunchWithScopedOutputAndCancellationCleansUp() {
        showHost()
        val captured = AtomicReference<Intent?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != MediaStore.ACTION_IMAGE_CAPTURE) return null
                captured.set(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            startReceipt("receipt_camera")
            composeRule.waitForIdle()
            val intent = requireNotNull(captured.get()) { "Camera never reached the Android activity launch" }
            val uri = requireNotNull(intent.clipData?.getItemAt(0)?.uri)
            assertEquals("content", uri.scheme)
            assertEquals(instrumentation.targetContext.packageName + ".receipt", uri.authority)
            assertTrue(uri.path.orEmpty().startsWith("/receipt_camera/receipt-"))
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            assertEquals(flags, intent.flags and flags)
            assertEquals(1, intent.clipData?.itemCount)
            composeRule.onNodeWithTag("receipt_error_title").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_entry_receipt").performScrollTo().assertIsDisplayed()
            assertTrue(File(instrumentation.targetContext.cacheDir, "receipt-capture").listFiles().orEmpty().isEmpty())
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun photoPickerActuallyLaunchesAndReturnsImageThroughRealOcrToReview() {
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "photo-owner", AssuranceLevel.AAL2)
        val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(owner))
        composeRule.setContent { MyFinHubTheme {
            ReceiptImportHost(
                auth = auth.value, authorized = auth.value is AuthShellUiState.Ready,
                activityItems = emptyList(),
                currentOwnerMayEdit = { it == owner.userId && auth.value is AuthShellUiState.Ready },
                continuationOwner = owner.userId,
            ) { ProductionQuickEntryScreen(QuickEntryUiState(), {}, {}) }
        } }
        val context = instrumentation.targetContext
        val directory = File(context.cacheDir, "receipt-capture").apply { check(isDirectory || mkdirs()) }
        val fixture = File.createTempFile("synthetic-receipt-", ".png", directory)
        val bitmap = Bitmap.createBitmap(1400, 700, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 66f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            listOf("ΔΟΚΙΜΗ STORE", "26/11/2026", "TOTAL 12.34 EUR").forEachIndexed { index, line ->
                canvas.drawText(line, 100f, 130f + index * 130f, paint)
            }
            fixture.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".receipt", fixture)
        val captured = AtomicReference<Intent?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                val action = intent.action
                if (action !in setOf(MediaStore.ACTION_PICK_IMAGES, Intent.ACTION_OPEN_DOCUMENT,
                        "androidx.activity.result.contract.action.SYSTEM_FALLBACK_PICK_IMAGES")) return null
                captured.set(Intent(intent))
                // Model ON_STOP before delivery while keeping the real registered launcher.
                auth.value = AuthShellUiState.Locked(owner, false, PinAttemptStatus(true, 5))
                return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            startReceipt("receipt_gallery")
            assertNotNull("Photo picker never reached the Android activity launch", captured.get())
            composeRule.onNodeWithTag("receipt_review_amount").assertDoesNotExist()
            composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
            composeRule.waitUntil(timeoutMillis = 45_000) {
                composeRule.onAllNodesWithTag("receipt_review_amount").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("receipt_review_amount").assertTextContains("12.34")
            composeRule.onNodeWithTag("receipt_error_title").assertDoesNotExist()
        } finally {
            instrumentation.removeMonitor(monitor)
            fixture.delete()
        }
    }

    @Test
    fun qrScannerCannotPublishAfterLockAndNewRequestIsIndependent() {
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "test-owner", AssuranceLevel.AAL2)
        val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(owner))
        val callback = AtomicReference<((ReceiptQrRead) -> Unit)?>(null)
        val result = ReceiptQrRead(ReceiptQrStatus.AADE,
            FiscalReceiptQr(1835, LocalDateTime.of(2026, 11, 26, 10, 37), "synthetic"))
        composeRule.setContent {
            MyFinHubTheme {
                ReceiptImportHost(
                    auth = auth.value,
                    authorized = auth.value is AuthShellUiState.Ready,
                    activityItems = emptyList(),
                    currentOwnerMayEdit = { it == owner.userId && auth.value is AuthShellUiState.Ready },
                    // Camera hardware is tested separately; this test exercises the production
                    // request/authority/review boundary using a deterministic decoded result.
                    qrScanner = { read, _, _ ->
                        callback.set(read)
                        Text("Scanner", Modifier.testTag("synthetic_live_scanner"))
                    },
                ) {
                    ProductionQuickEntryScreen(QuickEntryUiState(), {}, {})
                }
            }
        }
        startReceipt("receipt_scan_qr")
        composeRule.onNodeWithTag("synthetic_live_scanner").assertIsDisplayed()
        val stale = requireNotNull(callback.get())
        composeRule.runOnIdle {
            auth.value = AuthShellUiState.Locked(owner, false, PinAttemptStatus(true, 5))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("synthetic_live_scanner").assertDoesNotExist()
        composeRule.runOnIdle { stale(result) }
        composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("receipt_qr_source").assertDoesNotExist()
        startReceipt("receipt_scan_qr")
        composeRule.onNodeWithTag("synthetic_live_scanner").assertIsDisplayed()
        composeRule.runOnIdle { stale(result) }
        composeRule.onNodeWithTag("receipt_qr_source").assertDoesNotExist()
        composeRule.runOnIdle { requireNotNull(callback.get())(result) }
        composeRule.onNodeWithTag("receipt_review_amount").assertTextContains("18.35")
    }
    @Test fun ordinaryReviewedReceiptRetainsEditsAcrossSameOwnerLockButNotLogout() {
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "receipt-owner", AssuranceLevel.AAL2)
        val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(owner))
        val continuation = mutableStateOf<String?>(owner.userId)
        val callback = AtomicReference<((ReceiptQrRead) -> Unit)?>(null)
        val result = ReceiptQrRead(ReceiptQrStatus.AADE,
            FiscalReceiptQr(1835, LocalDateTime.of(2026, 11, 26, 10, 37), "synthetic"))
        composeRule.setContent { MyFinHubTheme {
            ReceiptImportHost(
                auth = auth.value, authorized = auth.value is AuthShellUiState.Ready,
                activityItems = emptyList(), continuationOwner = continuation.value,
                currentOwnerMayEdit = { it == owner.userId && auth.value is AuthShellUiState.Ready },
                qrScanner = { read, _, _ ->
                    callback.set(read)
                    Text("Scanner", Modifier.testTag("synthetic_live_scanner"))
                },
            ) { ProductionQuickEntryScreen(QuickEntryUiState(), {}, {}) }
        } }
        startReceipt("receipt_scan_qr")
        composeRule.onNodeWithTag("synthetic_live_scanner").assertIsDisplayed()
        composeRule.runOnIdle { requireNotNull(callback.get())(result) }
        composeRule.onNodeWithTag("receipt_review_amount").performScrollTo().performTextReplacement("19.45")
        composeRule.onNodeWithTag("receipt_review_merchant").performScrollTo().performTextReplacement("Synthetic shop")
        composeRule.onNodeWithTag("receipt_review_date").performScrollTo().performTextReplacement("2026-11-25")
        composeRule.runOnIdle { auth.value = AuthShellUiState.NativeUnavailable(owner, "Synthetic local authorization unavailable") }
        composeRule.onNodeWithTag("receipt_review_amount").assertDoesNotExist()
        composeRule.runOnIdle { auth.value = AuthShellUiState.Loading }
        composeRule.onNodeWithTag("receipt_review_amount").assertDoesNotExist()
        composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
        composeRule.onNodeWithTag("receipt_review_amount").assertTextContains("19.45")
        composeRule.onNodeWithTag("receipt_review_merchant").assertTextContains("Synthetic shop")
        composeRule.onNodeWithTag("receipt_review_date").assertTextContains("2026-11-25")
        composeRule.runOnIdle { continuation.value = null; auth.value = AuthShellUiState.Loading }
        composeRule.onNodeWithTag("receipt_review_amount").assertDoesNotExist()
        composeRule.runOnIdle { continuation.value = owner.userId; auth.value = AuthShellUiState.Ready(owner) }
        composeRule.onNodeWithTag("receipt_review_amount").assertDoesNotExist()
    }

    @Test fun bankInboxNavigationResumesOnlyForSameOwnerAndRereadsPermissionState() {
        val owner = AuthSession("synthetic-access", "synthetic-refresh", Long.MAX_VALUE, "inbox-resume-owner", AssuranceLevel.AAL2)
        val auth = mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(owner))
        val requested = mutableStateOf(true)
        composeRule.setContent { MyFinHubTheme {
            ReceiptImportHost(
                auth = auth.value, authorized = auth.value is AuthShellUiState.Ready,
                activityItems = emptyList(),
                currentOwnerMayEdit = { it == owner.userId && auth.value is AuthShellUiState.Ready },
                bankInboxRequested = requested.value, onBankInboxOpened = { requested.value = false },
            ) { ProductionQuickEntryScreen(QuickEntryUiState(), {}, {}) }
        } }
        composeRule.onNodeWithText("Εισερχόμενα τραπεζικά SMS").assertIsDisplayed()
        composeRule.runOnIdle { auth.value = AuthShellUiState.Locked(owner, false, PinAttemptStatus(true, 5)) }
        composeRule.onNodeWithText("Εισερχόμενα τραπεζικά SMS").assertDoesNotExist()
        composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner) }
        composeRule.onNodeWithText("Εισερχόμενα τραπεζικά SMS").assertIsDisplayed()
        composeRule.runOnIdle { auth.value = AuthShellUiState.Ready(owner.copy(userId = "different-owner")) }
        composeRule.onNodeWithText("Εισερχόμενα τραπεζικά SMS").assertDoesNotExist()
    }

}


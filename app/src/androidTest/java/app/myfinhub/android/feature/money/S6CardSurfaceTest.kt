package app.myfinhub.android.feature.money

import app.myfinhub.android.app.rememberOwnerProductStateHolder
import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.core.data.CanonicalCreditStatementView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class S6CardSurfaceTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val debit = MoneyCard(
        id = "debit",
        nickname = "Καθημερινή",
        last4 = "4242",
        kind = "Χρεωστική",
        currentBalance = 0.0,
        limit = null,
        vaultState = VaultState.AVAILABLE,
        network = "VISA",
        bankId = "piraeus",
        canonicalKind = "debit",
    )

    private val credit = MoneyCard(
        id = "credit",
        nickname = "Πιστωτική ταξιδιών",
        last4 = "1881",
        kind = "Πιστωτική",
        currentBalance = 312.20,
        limit = 2_000.0,
        vaultState = VaultState.LOCKED,
        network = "MASTERCARD",
        bankId = "revolut",
        canonicalKind = "credit",
    )

    @Test
    fun companionCreditDetail_keepsPaymentsAndSecureCardAccessWithoutWebManagement() {
        var openedSecureCardId: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardDetailScreen(
                    card = credit,
                    onBack = {},
                    companionMode = true,
                    onSaveCardProfile = {},
                    onSaveCreditBillingSettings = {},
                    onAddCreditRateVersion = {},
                    onRemoveCard = {},
                    onOpenSecureDetails = { openedSecureCardId = it },
                )
            }
        }

        composeRule.onNodeWithTag("card_detail_payment_action").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Καταχώριση αγοράς").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("card_credit_tools_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("card_credit_terms").assertDoesNotExist()
        composeRule.onNodeWithTag("card_edit_profile").assertDoesNotExist()
        composeRule.onNodeWithText("Αφαίρεση από το MyFinHub").assertDoesNotExist()
        composeRule.onNodeWithText("Διαχείριση κάρτας").assertDoesNotExist()
        // The section title describes the protected data; the button is an action,
        // not an accidental second identical heading.
        assertEquals(1, composeRule.onAllNodesWithText("Στοιχεία κάρτας").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Επεξεργασία στοιχείων").performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(credit.id, openedSecureCardId) }
    }

    @Test
    fun walletCards_useStackedPresentation_andRouteByStableId() {
        var opened: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalWalletScreen(
                    state = MoneyUiState(cards = listOf(debit, credit)),
                    onOpenAccount = {},
                    onOpenNetPosition = {},
                    onOpenCard = { opened = it },
                    onAddCard = {},
                    cardSecretState = CardSecretUiState.Revealed(
                        cardId = "debit",
                        pan = "4242424242424242",
                        expiry = "12/30",
                        cvv = "123",
                    ),
                    onOpenLoans = {},
                    onOpenLending = {},
                    amountsVisibleOverride = true,
                )
            }
        }

        composeRule.onNode(hasText("Κάρτες") and hasClickAction()).performClick()
        composeRule.onNodeWithTag("credit_card_stack").assertIsDisplayed()
        composeRule.onNodeWithTag("credit_card_debit").assertIsDisplayed()
        // Ensure the small visible pagination dot has a full accessible touch target.
        val dotBounds = composeRule.onNodeWithTag("credit_card_dot_credit").fetchSemanticsNode().boundsInRoot
        val minTouchPx = with(composeRule.density) { 48.dp.toPx() }
        assertTrue("Card selector needs >=48dp width", dotBounds.width >= minTouchPx - 0.5f)
        assertTrue("Card selector needs >=48dp height", dotBounds.height >= minTouchPx - 0.5f)
        composeRule.onNodeWithTag("credit_card_dot_credit").performClick()
        composeRule.onNodeWithTag("credit_card_credit").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals("credit", opened) }
    }

    @Test
    fun companionCards_paymentLabelIsAccurateForPartialPayment_andTargetsChosenCreditId() {
        var requestedPaymentFor: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalWalletScreen(
                    state = MoneyUiState(cards = listOf(credit)),
                    cardsOnly = true,
                    companionMode = true,
                    onOpenAccount = {},
                    onOpenNetPosition = {},
                    onOpenCard = {},
                    onAddCard = {},
                    onPayCreditCard = { requestedPaymentFor = it },
                    onOpenLoans = {},
                    onOpenLending = {},
                    amountsVisibleOverride = true,
                )
            }
        }
        composeRule.onNodeWithTag("card_companion_payment")
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Εξόφληση πιστωτικής").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals("credit", requestedPaymentFor) }
    }

    @Test
    fun verticalCardSwipesRotateOneMixedDebitCreditStackWithoutNavigationArrows() {
        var activeCard: String? = null
        var detailOpened: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CreditCardStack(
                    cards = listOf(debit, credit),
                    secretState = CardSecretUiState.Hidden(),
                    onActiveCardChanged = { activeCard = it },
                    onOpenCard = { detailOpened = it },
                    onDeleteCard = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals("debit", activeCard) }
        composeRule.onNodeWithTag("credit_card_debit").performTouchInput {
            val inset = (bottom - top) * .18f
            swipeUp(startY = bottom - inset, endY = top + inset, durationMillis = 400L)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("credit", activeCard)
            assertEquals(null, detailOpened)
        }
        composeRule.onNodeWithTag("credit_card_credit").performTouchInput {
            val inset = (bottom - top) * .18f
            swipeDown(startY = top + inset, endY = bottom - inset, durationMillis = 400L)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals("debit", activeCard) }
    }

    @Test
    fun longCreditHistoryExpandsInlineWithoutLeavingSelectedCard() {
        val activities = (1..19).map { index ->
            MoneyCardActivity(
                id = "event-$index",
                dateLabel = "2026-10-${index.toString().padStart(2, '0')}",
                title = "Αγορά $index",
                amount = index.toDouble(),
                kind = MoneyCardActivityKind.PURCHASE,
            )
        }
        var selectedEvent: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InlineCreditCardWorkspace(
                        card = credit.copy(activity = activities),
                        statements = emptyList(),
                        amountsVisible = false,
                        onPayCard = {},
                        onAddPurchase = {},
                        onOpenActivity = { selectedEvent = it },
                        onOpenDetails = {},
                    )
                }
            }
        }
        composeRule.onNodeWithTag("inline_credit_activity_event-8").assertExists()
        assertTrue(composeRule.onAllNodesWithTag("inline_credit_activity_event-9").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("inline_credit_load_more").performScrollTo().performClick()
        composeRule.onNodeWithTag("inline_credit_activity_event-9").assertExists()
        composeRule.onNodeWithTag("inline_credit_load_more").performScrollTo().performClick()
        composeRule.onNodeWithTag("inline_credit_activity_event-17").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("event-17", selectedEvent) }
        assertTrue(composeRule.onAllNodesWithText("17,00", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun creditStatementHistoryRevealsOlderCyclesInlineWithoutNewScreen() {
        val cycles = (1..9).map { index ->
            CanonicalCreditStatementView(
                id = "statement-$index",
                cardId = "credit",
                openDate = "2026-${index.toString().padStart(2, '0')}-01",
                closeDate = "2026-${index.toString().padStart(2, '0')}-28",
                dueDate = "2026-${index.toString().padStart(2, '0')}-30",
                boundaryRule = "calendar_month",
                purchaseIds = emptyList(),
                paymentIds = emptyList(),
                purchaseTotal = index.toDouble(),
                paymentTotal = 0.0,
                remaining = index.toDouble(),
                status = "closed",
            )
        }
        composeRule.setContent {
            MyFinHubTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InlineCreditCardWorkspace(
                        card = credit,
                        statements = cycles,
                        amountsVisible = false,
                        onPayCard = {},
                        onAddPurchase = {},
                        onOpenActivity = {},
                        onOpenDetails = {},
                    )
                }
            }
        }
        assertTrue(composeRule.onAllNodesWithText("2026-05-01", substring = true)
            .fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("inline_credit_more_statements").performScrollTo().performClick()
        assertTrue(composeRule.onAllNodesWithText("2026-05-01", substring = true)
            .fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("inline_credit_more_statements").performScrollTo().performClick()
        assertTrue(composeRule.onAllNodesWithText("2026-09-01", substring = true)
            .fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun creditDetail_onlyShowsCurrentCard_andReturnsWithoutASecondSwitcher() {
        var payments = 0
        var purchases = 0
        var backs = 0
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardDetailScreen(
                    card = credit,
                    companionMode = true,
                    onPayCard = { payments++ },
                    onAddPurchase = { purchases++ },
                    onBack = { backs++ },
                )
            }
        }

        composeRule.onNodeWithText("Πιστωτική ταξιδιών").assertIsDisplayed()
        composeRule.onNodeWithText("Καθημερινή").assertDoesNotExist()
        composeRule.onNodeWithTag("card_switcher").assertDoesNotExist()
        composeRule.onNodeWithText("Αλλαγή κάρτας").assertDoesNotExist()
        composeRule.onNodeWithText("Τρέχουσα οφειλή").assertIsDisplayed()
        composeRule.onNodeWithText("Πιστωτικό όριο").assertIsDisplayed()
        composeRule.onNodeWithText("Διαθέσιμη πίστωση").assertIsDisplayed()
        composeRule.onNodeWithText("Πληρωμή κάρτας").performScrollTo().performClick()
        composeRule.onNodeWithText("Καταχώριση αγοράς").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Πίσω").performClick()
        composeRule.runOnIdle {
            assertEquals(1, payments)
            assertEquals(1, purchases)
            assertEquals(1, backs)
        }
    }

    @Test
    fun cardCreation_usesSelectorSheets_andCreditFieldsRemainConditional() {
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardCreateScreen(
                    cards = emptyList(),
                    onCreate = {},
                    onBack = {},
                )
            }
        }

        composeRule.onNodeWithText("στο κρυπτογραφημένο θησαυροφυλάκιο του MyFinHub.", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("κρυπτογραφημένα στη συσκευή", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("card_create_provider").performScrollTo().performClick()
        composeRule.onNodeWithTag("card_create_provider_revolut").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Revolut").assertIsDisplayed()

        composeRule.onNodeWithTag("card_create_kind").performScrollTo().performClick()
        composeRule.onNodeWithTag("card_create_kind_credit").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Πιστωτικό όριο (προαιρετικό)").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("card_create_network").performScrollTo().performClick()
        composeRule.onNodeWithTag("card_create_network_mastercard").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Mastercard").assertIsDisplayed()
        composeRule.onNodeWithTag("card_create_pan").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("card_create_expiry").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("card_create_cvv").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun newCardWithLegacySizedPanCannotCreateAnUnsynchronizableCard() {
        var creates = 0
        var secretWrites = 0
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardCreateScreen(
                    cards = emptyList(),
                    onCreate = { creates++ },
                    onSaveCardDetails = { _, pan, expiry, cvv ->
                        secretWrites++
                        pan.fill('\u0000')
                        expiry.fill('\u0000')
                        cvv.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Όνομα κάρτας").performTextInput("Sample card")
        composeRule.onNodeWithTag("card_create_pan").performScrollTo().performTextInput("123456789012345")
        composeRule.onNodeWithTag("card_create_expiry").performScrollTo().performTextInput("1230")
        composeRule.onNodeWithTag("card_create_cvv").performScrollTo().performTextInput("123")
        composeRule.onNodeWithText("Δημιουργία κάρτας").performScrollTo().performClick()
        composeRule.onNodeWithText("Ο αριθμός κάρτας πρέπει να έχει ακριβώς 16 ψηφία.").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(0, creates)
            assertEquals(0, secretWrites)
        }
    }

    @Test
    fun cardDetail_routesToProtectedSurface_andUsesExplicitArchiveLanguage() {
        var secureCardId: String? = null
        var removedCardId: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardDetailScreen(
                    card = credit,
                    onOpenSecureDetails = { secureCardId = it },
                    onRemoveCard = { removedCardId = it },
                    onBack = {},
                )
            }
        }

        composeRule.onNodeWithTag("card_secure_details").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("credit", secureCardId) }
        composeRule.onNodeWithText("Αφαίρεση από το MyFinHub").performScrollTo().performClick()
        composeRule.onNodeWithText("Δεν ακυρώνεται στην τράπεζα.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("μπορεί να επανέλθει", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_remove_card").performClick()
        composeRule.runOnIdle { assertEquals("credit", removedCardId) }
    }

    @Test
    fun partialSecretCleanup_offersRetryWithoutRepeatingCardRemoval() {
        var retryCardId: String? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardDetailScreen(
                    cardId = "credit",
                    card = null,
                    cleanupState = CardSecretCleanupUiState.Failure(
                        cardId = "credit",
                        serverCleanupPending = false,
                        localCleanupPending = true,
                    ),
                    onRetryCleanup = { retryCardId = it },
                    onBack = {},
                )
            }
        }

        composeRule.onNodeWithText("Εκκρεμεί: τοπικά στοιχεία κάρτας.").assertIsDisplayed()
        composeRule.onNodeWithText("Δοκιμή καθαρισμού ξανά").performClick()
        composeRule.runOnIdle { assertEquals("credit", retryCardId) }
    }

    @Test
    fun cardSecretRevealIsScreenshotProtectedAndRestoresThePreviousWindowFlag() {
        var secretState by mutableStateOf<CardSecretUiState>(CardSecretUiState.Hidden("credit"))
        var screenVisible by mutableStateOf(true)
        var hostActivity: Activity? = null
        composeRule.setContent {
            hostActivity = LocalContext.current.findSecureCardHostActivity()
            MyFinHubTheme {
                if (screenVisible) {
                    CanonicalCardSecureDetailsScreen(
                        cardId = "credit",
                        card = credit,
                        secretState = secretState,
                        onReveal = {},
                        onSaveEditedSecrets = { _, pan, expiry, cvv ->
                            pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                        },
                        onBack = {},
                    )
                }
            }
        }
        val window = requireNotNull(hostActivity?.window) { "Host Activity required" }
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        composeRule.runOnIdle {
            assertEquals(0, window.attributes.flags and flag)
            secretState = CardSecretUiState.Revealed("credit", "4111111111111111", "12/30", "123")
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            secretState = CardSecretUiState.AuthRejected
        }
        composeRule.runOnIdle {
            assertEquals(0, window.attributes.flags and flag)
            secretState = CardSecretUiState.Revealed("credit", "4111111111111111", "12/30", "123")
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            screenVisible = false
        }
        composeRule.runOnIdle {
            assertEquals(0, window.attributes.flags and flag)
            // Respect FLAG_SECURE established independently before a reveal.
            window.addFlags(flag)
            screenVisible = true
            secretState = CardSecretUiState.Revealed("credit", "4111111111111111", "12/30", "123")
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            secretState = CardSecretUiState.AuthRejected
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            window.clearFlags(flag)
        }
    }

    @Test
    fun revealedWalletAndDetailsShareScreenshotProtectionUntilLastSurfaceCloses() {
        var state by mutableStateOf<CardSecretUiState>(CardSecretUiState.Hidden("credit"))
        var showWallet by mutableStateOf(true)
        var showDetails by mutableStateOf(false)
        var host: Activity? = null
        composeRule.setContent {
            host = LocalContext.current.findSecureCardHostActivity()
            MyFinHubTheme {
                Column {
                    if (showWallet) {
                        CreditCardStack(
                            cards = listOf(credit), secretState = state,
                            onActiveCardChanged = {}, onOpenCard = {}, onDeleteCard = {},
                        )
                    }
                    if (showDetails) {
                        CanonicalCardSecureDetailsScreen(
                            cardId = "credit", card = credit, secretState = state,
                            onReveal = {}, onSaveEditedSecrets = { _, pan, expiry, cvv ->
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    }, onBack = {},
                        )
                    }
                }
            }
        }
        val window = requireNotNull(host?.window)
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        composeRule.runOnIdle {
            assertEquals(0, window.attributes.flags and flag)
            state = CardSecretUiState.Revealed("credit", "5555444433331881", "09/31", "731")
        }
        composeRule.runOnIdle {
            assertTrue("Wallet full-secret face must block screenshots", window.attributes.flags and flag != 0)
            showDetails = true
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            showWallet = false
        }
        composeRule.runOnIdle {
            assertTrue("Details still reveals secrets", window.attributes.flags and flag != 0)
            state = CardSecretUiState.AuthRejected
        }
        composeRule.runOnIdle {
            assertEquals("All leases revoked", 0, window.attributes.flags and flag)
            showDetails = false
            window.addFlags(flag)
            showWallet = true
            state = CardSecretUiState.Revealed("credit", "5555444433331881", "09/31", "731")
        }
        composeRule.runOnIdle {
            assertTrue(window.attributes.flags and flag != 0)
            showWallet = false
        }
        composeRule.runOnIdle {
            assertTrue("Pre-existing FLAG_SECURE must survive lease release",
                window.attributes.flags and flag != 0)
            window.clearFlags(flag)
        }
    }

    @Test
    fun secureEditor_dropsSensitiveDraftsImmediatelyWhenVaultAuthorityIsRevoked() {
        var state by mutableStateOf<CardSecretUiState>(
            CardSecretUiState.Revealed(cardId = "credit", pan = null, expiry = null, cvv = null),
        )
        var saved: List<String?>? = null
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardSecureDetailsScreen(
                    cardId = "credit", card = credit, secretState = state,
                    onReveal = {},
                    onSaveEditedSecrets = { id, pan, expiry, cvv ->
                        assertEquals("credit", id)
                        saved = listOf(pan?.concatToString(), expiry?.concatToString(), cvv?.concatToString())
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithTag("card_secure_pan_editor").performTextInput("4000000000000002")
        composeRule.onNodeWithTag("card_secure_expiry_editor").performTextInput("11/31")
        composeRule.onNodeWithTag("card_secure_cvv_editor").performScrollTo().performTextInput("789")

        composeRule.runOnIdle { state = CardSecretUiState.AuthRejected }
        for (tag in listOf("card_secure_pan_editor", "card_secure_expiry_editor", "card_secure_cvv_editor", "card_secure_save")) {
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }
        composeRule.onNodeWithText("Η ασφαλής συνεδρία έληξε. Χρειάζεται νέα σύνδεση.").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(null, saved)
            state = CardSecretUiState.Revealed(cardId = "credit", pan = null, expiry = null, cvv = null)
        }

        // A newly authorized read opens only a fresh editor, never the prior draft.
        composeRule.onNodeWithTag("card_secure_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("card_secure_pan_editor").performTextInput("4111111111111111")
        composeRule.onNodeWithTag("card_secure_expiry_editor").performTextInput("12/32")
        composeRule.onNodeWithTag("card_secure_cvv_editor").performScrollTo().performTextInput("123")
        composeRule.onNodeWithTag("card_secure_save").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("4111111111111111", "12/32", "123"), saved)
        }
    }

    @Test
    fun hiddenCardAfterNetworkLossOffersExplicitRetryOnlyWhenVaultIsAuthorized() {
        var authorized by mutableStateOf(false)
        var revealCalls = 0
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardSecureDetailsScreen(
                    cardId = "credit",
                    card = credit,
                    secretState = CardSecretUiState.Hidden("credit"),
                    serverAccessAllowed = authorized,
                    onReveal = { revealCalls += 1 },
                    onSaveEditedSecrets = { _, pan, expiry, cvv ->
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText(
            "Απαιτείται επιβεβαιωμένη online σύνδεση για επεξεργασία των ασφαλών στοιχείων.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").assertDoesNotExist()
        composeRule.onNodeWithText("Φόρτωση στοιχείων κάρτας…").assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(0, revealCalls)
            authorized = true
        }

        // Connectivity recovery alone never triggers another secret read.
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, revealCalls) }
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").performClick()
        composeRule.runOnIdle { assertEquals(1, revealCalls) }

        composeRule.runOnIdle { authorized = false }
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, revealCalls) }
    }

    @Test
    fun secureCardDetailsOnlyFetchesOnExplicitRetryNotOnComposition() {
        var loadCalls = 0
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardSecureDetailsScreen(
                    cardId = "credit",
                    card = credit,
                    secretState = CardSecretUiState.Hidden("credit"),
                    serverAccessAllowed = true,
                    onReveal = { loadCalls += 1 },
                    onSaveEditedSecrets = { _, pan, expiry, cvv ->
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, loadCalls) }
        composeRule.onNodeWithText("Φόρτωση για επεξεργασία").performClick()
        composeRule.runOnIdle { assertEquals(1, loadCalls) }
    }

    @Test
    fun cardDetails_opensSingleEditFormWithoutReadOnlyDuplicateValues() {
        var loadCalls = 0
        composeRule.setContent {
            MyFinHubTheme {
                CanonicalCardSecureDetailsScreen(
                    cardId = "credit",
                    card = credit,
                    secretState = CardSecretUiState.Revealed(
                        cardId = "credit",
                        pan = "5555444433331881",
                        expiry = "09/31",
                        cvv = "731",
                    ),
                    onReveal = { loadCalls += 1 },
                    onSaveEditedSecrets = { _, pan, expiry, cvv ->
                        pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        }

        for (tag in listOf("card_secure_pan_editor", "card_secure_expiry_editor", "card_secure_cvv_editor")) {
            composeRule.onNodeWithTag(tag).assertExists()
        }
        composeRule.onNodeWithTag("card_secure_save").assertIsNotEnabled()
        for (description in listOf("Αντιγραφή αριθμού", "Αντιγραφή λήξης", "Αντιγραφή CVV",
            "Αριθμός. Πλήρης τιμή εμφανίζεται.", "Λήξη. Πλήρης τιμή εμφανίζεται.", "CVV. Πλήρης τιμή εμφανίζεται.")) {
            composeRule.onNodeWithContentDescription(description).assertDoesNotExist()
        }
        // Navigation already issued the initial GET via onCardDetailOpened;
        // rendering the secure details must not issue a second onReveal.
        composeRule.runOnIdle { assertEquals(0, loadCalls) }
    }
    @Test
    fun unifiedEditorCanEditOnlyCvvWithoutRewritingLegacyPanOrExpiredExpiry() {
        var calls = 0
        var sent: List<String?>? = null
        var authorized by mutableStateOf(true)
        composeRule.setContent { MyFinHubTheme {
            CanonicalCardSecureDetailsScreen(
                cardId = "credit", card = credit,
                secretState = CardSecretUiState.Revealed("credit", "1234567890123456789", "01/20", "1234"),
                serverAccessAllowed = authorized,
                onReveal = {},
                onSaveEditedSecrets = { _, pan, expiry, cvv ->
                    calls++
                    sent = listOf(pan?.concatToString(), expiry?.concatToString(), cvv?.concatToString())
                    pan?.fill('\u0000'); expiry?.fill('\u0000'); cvv?.fill('\u0000')
                },
                onBack = {},
            )
        } }
        composeRule.onNodeWithTag("card_secure_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("card_secure_cvv_editor").performScrollTo().performTextReplacement("12")
        composeRule.onNodeWithTag("card_secure_save").performScrollTo().performClick()
        composeRule.onNodeWithText("Το CVV πρέπει να έχει ακριβώς 3 ψηφία.").assertExists()
        composeRule.runOnIdle { assertEquals(0, calls) }
        composeRule.onNodeWithTag("card_secure_cvv_editor").performScrollTo().performTextReplacement("987")
        composeRule.onNodeWithTag("card_secure_save").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, calls)
            assertEquals(listOf(null, null, "987"), sent)
            authorized = false
        }
        composeRule.onNodeWithTag("card_secure_save").assertDoesNotExist()
        composeRule.onNodeWithTag("card_secure_pan_editor").assertDoesNotExist()
        composeRule.onNodeWithTag("card_secure_cvv_editor").assertDoesNotExist()
    }

    @Test fun backgroundLockRetainsCardProfileDraftButClearsEveryVaultInput() {
        val unlocked = mutableStateOf(true)
        var creates = 0
        var secretWrites = 0
        composeRule.setContent { MyFinHubTheme {
            val holder = rememberOwnerProductStateHolder("owner")
            if (unlocked.value) holder.SaveableStateProvider("product") {
                CanonicalCardCreateScreen(
                    cards = emptyList(),
                    onCreate = { creates++ },
                    onSaveCardDetails = { _, pan, expiry, cvv ->
                        secretWrites++
                        pan.fill('\u0000'); expiry.fill('\u0000'); cvv.fill('\u0000')
                    },
                    onBack = {},
                )
            }
        } }
        composeRule.onNodeWithText("Όνομα κάρτας").performTextInput("Travel card")
        composeRule.onNodeWithTag("card_create_pan").performScrollTo().performTextInput("4242424242424242")
        composeRule.onNodeWithTag("card_create_expiry").performScrollTo().performTextInput("1239")
        composeRule.onNodeWithTag("card_create_cvv").performScrollTo().performTextInput("123")
        composeRule.runOnIdle { unlocked.value = false }
        composeRule.onNodeWithTag("card_create_pan").assertDoesNotExist()
        composeRule.runOnIdle { unlocked.value = true }
        composeRule.onNodeWithText("Travel card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Για την ασφάλειά σου, συμπλήρωσε ξανά", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Δημιουργία κάρτας").performScrollTo().performClick()
        composeRule.onNodeWithText("Ο αριθμός κάρτας πρέπει να έχει ακριβώς 16 ψηφία.").assertIsDisplayed()
        composeRule.onNodeWithTag("card_create_pan").performScrollTo().performTextInput("4242424242424242")
        composeRule.onNodeWithText("Δημιουργία κάρτας").performScrollTo().performClick()
        composeRule.onNodeWithText("Η λήξη πρέπει να είναι μη ληγμένη, σε MM/YY.").assertIsDisplayed()
        composeRule.onNodeWithTag("card_create_expiry").performScrollTo().performTextInput("1239")
        composeRule.onNodeWithText("Δημιουργία κάρτας").performScrollTo().performClick()
        composeRule.onNodeWithText("Το CVV πρέπει να έχει ακριβώς 3 ψηφία.").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(0, creates)
            assertEquals(0, secretWrites)
        }
    }

    @Test fun backgroundLockDoesNotOfferSecondSubmissionOfAnUnconfirmedCard() {
        val unlocked = mutableStateOf(true)
        var creates = 0
        var exits = 0
        composeRule.setContent { MyFinHubTheme {
            val holder = rememberOwnerProductStateHolder("owner")
            if (unlocked.value) holder.SaveableStateProvider("product") {
                CanonicalCardCreateScreen(
                    cards = emptyList(),
                    onCreate = { creates++ },
                    onBack = { exits++ },
                )
            }
        } }
        composeRule.onNodeWithText("Όνομα κάρτας").performTextInput("Travel card")
        composeRule.onNodeWithTag("card_create_pan").performScrollTo().performTextInput("4242424242424242")
        composeRule.onNodeWithTag("card_create_expiry").performScrollTo().performTextInput("1239")
        composeRule.onNodeWithTag("card_create_cvv").performScrollTo().performTextInput("123")
        composeRule.onNodeWithText("Δημιουργία κάρτας").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, creates); unlocked.value = false }
        composeRule.onNodeWithTag("card_create_pan").assertDoesNotExist()
        composeRule.runOnIdle { unlocked.value = true }
        composeRule.onNodeWithText("Έχει ζητηθεί αποθήκευση").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Πίσω").performClick()
        composeRule.runOnIdle { assertEquals(1, creates); assertEquals(1, exits) }
    }

}

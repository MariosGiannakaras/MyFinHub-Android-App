package app.myfinhub.android

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.fragment.app.FragmentActivity
import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthFactor
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.security.BiometricCapability
import app.myfinhub.android.core.security.BiometricGateway
import app.myfinhub.android.core.security.BiometricResult
import app.myfinhub.android.core.security.PinAttemptStatus
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.auth.AuthShellScreen
import app.myfinhub.android.feature.auth.AuthShellUiState
import app.myfinhub.android.feature.auth.SharedBiometricUnavailable
import app.myfinhub.android.feature.auth.strongBiometricEnrollmentIntent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AuthShellTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<AuthTestActivity>()

    @Test
    fun sharedBiometricAvailabilityExplainsServerOrDeviceWithoutGrantingAccess() {
        var state by mutableStateOf<AuthShellUiState>(AuthShellUiState.SharedLocked(
            aal2Session(), requiresPin = true,
            biometricUnavailable = SharedBiometricUnavailable.SERVER_UNAVAILABLE,
        ))
        composeRule.setContent {
            AuthShellTestContent(
                state = state, biometricGateway = FakeBiometricGateway(BiometricCapability.AVAILABLE),
            )
        }
        composeRule.onNodeWithTag("shared_biometric_unavailable").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ξεκλείδωμα με βιομετρικά").assertDoesNotExist()
        composeRule.onNodeWithTag("shared_biometric_settings").assertDoesNotExist()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertExists()
        composeRule.runOnIdle {
            state = (state as AuthShellUiState.SharedLocked).copy(
                biometricUnavailable = SharedBiometricUnavailable.DEVICE_NOT_ENROLLED,
            )
        }
        composeRule.onNodeWithTag("shared_biometric_settings").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ξεκλείδωμα και ενεργοποίηση βιομετρικών").assertDoesNotExist()
        composeRule.runOnIdle {
            state = (state as AuthShellUiState.SharedLocked).copy(
                biometricUnavailable = null, canEnrollBiometric = true,
            )
        }
        composeRule.onNodeWithTag("shared_biometric_settings").assertDoesNotExist()
        composeRule.onNodeWithText("Ξεκλείδωμα και ενεργοποίηση βιομετρικών").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun strongBiometricSettingsNeverRequestsDeviceCredentialAsBiometric() {
        val intent = strongBiometricEnrollmentIntent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            assertEquals(Settings.ACTION_BIOMETRIC_ENROLL, intent.action)
            assertEquals(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG,
                intent.getIntExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, 0))
        } else assertEquals(Settings.ACTION_SECURITY_SETTINGS, intent.action)
    }

    @Test
    fun appPinAndTotpExcludeAutofillAndRestoreAccountLoginPolicy() {
        var state by mutableStateOf<AuthShellUiState>(AuthShellUiState.Login())
        var host: View? = null
        composeRule.setContent {
            val view = LocalView.current
            // The real hosting ViewGroup must exclude all Compose descendants;
            // the inner view can legitimately report YES for virtual autofill.
            SideEffect { host = requireNotNull(view.parent as? View) }
            AuthShellTestContent(state = state,
                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE))
        }
        val original = composeRule.runOnIdle { requireNotNull(host).importantForAutofill }
        composeRule.runOnIdle {
            state = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true)
        }
        composeRule.runOnIdle {
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,
                requireNotNull(host).importantForAutofill)
            state = AuthShellUiState.Mfa(aal1Session(), AuthFactor("synthetic", "totp", "verified", "Authenticator"))
        }
        composeRule.runOnIdle {
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,
                requireNotNull(host).importantForAutofill)
            state = AuthShellUiState.Login()
        }
        composeRule.runOnIdle { assertEquals(original, requireNotNull(host).importantForAutofill) }
    }

    @Test
    fun loginExposesOnlyAccountAuthenticationInputs() {
        composeRule.setContent {
            AuthShellTestContent(
                state = AuthShellUiState.Login(),
                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
            )
        }

        composeRule.onNodeWithText("Σύνδεση στο MyFinHub").assertIsDisplayed()
        composeRule.onNodeWithText("Email").assertIsDisplayed()
        composeRule.onNodeWithText("Κωδικός").assertIsDisplayed()
        composeRule.onNodeWithText("Supabase URL").assertDoesNotExist()
        composeRule.onNodeWithText("Vercel project").assertDoesNotExist()
    }

    @Test
    fun totpStateExposesAuthenticatorChallengeOnly() {
        composeRule.setContent {
            AuthShellTestContent(
                state = AuthShellUiState.Mfa(
                    session = aal1Session(),
                    factor = AuthFactor("factor-synthetic", "totp", "verified", "Authenticator"),
                ),
                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
            )
        }

        composeRule.onNodeWithText("Επαλήθευση λογαριασμού").assertIsDisplayed()
        composeRule.onNodeWithText("Εξαψήφιος κωδικός").assertIsDisplayed()
    }

    @Test
    fun lockedStatePromptsBiometricFirstAndHonorsPinFallbackResult() {
        val gateway = FakeBiometricGateway(
            capability = BiometricCapability.AVAILABLE,
            result = BiometricResult.PinFallbackRequested,
        )
        var pinFallbackRequests = 0

        composeRule.setContent {
            AuthShellTestContent(
                state = AuthShellUiState.Locked(
                    session = aal2Session(),
                    showPin = false,
                    pinStatus = PinAttemptStatus(allowed = true, attemptsRemaining = 5),
                ),
                biometricGateway = gateway,
                onPinFallbackRequested = { pinFallbackRequests += 1 },
            )
        }

        composeRule.waitForIdle()
        assertEquals(1, gateway.authenticateCalls)
        assertEquals(1, pinFallbackRequests)
        composeRule.onNodeWithText("Ξεκλείδωμα με βιομετρικά").assertIsDisplayed()
    }

    @Test
    fun backgroundReturnHidesFinanceAndRequiresNewBiometricPromptEveryTime() {
        val gateway = FakeBiometricGateway(BiometricCapability.AVAILABLE)
        var currentState by mutableStateOf<AuthShellUiState>(AuthShellUiState.Ready(aal2Session()))
        composeRule.setContent {
            AuthShellTestContent(
                state = currentState,
                biometricGateway = gateway,
                readyContent = { Text("Private finance after unlock") },
            )
        }

        composeRule.onNodeWithText("Private finance after unlock").assertIsDisplayed()
        composeRule.runOnIdle {
            currentState = AuthShellUiState.Locked(
                session = aal2Session(), showPin = false,
                pinStatus = PinAttemptStatus(allowed = true, attemptsRemaining = 5),
            )
        }
        composeRule.onNodeWithText("Private finance after unlock").assertDoesNotExist()
        composeRule.waitForIdle()
        assertEquals(1, gateway.authenticateCalls)

        composeRule.runOnIdle { currentState = AuthShellUiState.Ready(aal2Session()) }
        composeRule.onNodeWithText("Private finance after unlock").assertIsDisplayed()
        composeRule.runOnIdle {
            currentState = AuthShellUiState.Locked(
                session = aal2Session(), showPin = false,
                pinStatus = PinAttemptStatus(allowed = true, attemptsRemaining = 5),
            )
        }
        composeRule.onNodeWithText("Private finance after unlock").assertDoesNotExist()
        composeRule.waitForIdle()
        assertEquals(2, gateway.authenticateCalls)
    }

    @Test
    fun lateBiometricResultCannotAuthenticateReplacementChallengeOrExit() {
        val gateway = DeferredBiometricGateway()
        val locked = AuthShellUiState.Locked(
            aal2Session(), false, PinAttemptStatus(true, 5), challengeId = 1L,
        )
        var currentState by mutableStateOf<AuthShellUiState>(locked)
        var successes = 0
        var fallbacks = 0
        composeRule.setContent {
            AuthShellTestContent(
                state = currentState, biometricGateway = gateway,
                onBiometricSuccess = { successes++ },
                onPinFallbackRequested = { fallbacks++ },
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(1, gateway.callbacks.size)
            currentState = locked.copy(challengeId = 2L)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(2, gateway.callbacks.size)
            gateway.callbacks[0](BiometricResult.Success)
            gateway.callbacks[0](BiometricResult.PinFallbackRequested)
            gateway.callbacks[0](BiometricResult.Error(1))
            assertEquals(0, successes)
            assertEquals(0, fallbacks)
            gateway.callbacks[1](BiometricResult.Success)
            gateway.callbacks[1](BiometricResult.Success)
            assertEquals(1, successes)
            currentState = locked.copy(challengeId = 3L)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(3, gateway.callbacks.size)
            currentState = AuthShellUiState.Login()
        }
        composeRule.onNodeWithText("Σύνδεση στο MyFinHub").assertIsDisplayed()
        composeRule.runOnIdle {
            gateway.callbacks[2](BiometricResult.Success)
            assertEquals(1, successes)
            assertEquals(0, fallbacks)
            assertEquals(2, gateway.cancelCalls)
        }
    }

    @Test
    fun biometricErrorOffersPinWithoutAutomaticPromptLoop() {
        val gateway = DeferredBiometricGateway()
        var currentState by mutableStateOf(
            AuthShellUiState.Locked(aal2Session(), false, PinAttemptStatus(true, 5), challengeId = 1L),
        )
        composeRule.setContent {
            AuthShellTestContent(
                state = currentState, biometricGateway = gateway,
                onPinFallbackRequested = { currentState = currentState.copy(showPin = true) },
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { gateway.callbacks.single()(BiometricResult.Error(1)) }
        composeRule.onNodeWithText("Δεν ολοκληρώθηκαν τα βιομετρικά. Δοκίμασε ξανά ή χρησιμοποίησε το PIN.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("PIN εφαρμογής").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, gateway.callbacks.size) }
    }

    @Test
    fun pinDraftIsClearedForReplacementChallengeAndBusyBlocksDuplicateInteraction() {
        var currentState by mutableStateOf(
            AuthShellUiState.Locked(aal2Session(), true, PinAttemptStatus(true, 5), challengeId = 1L),
        )
        var submitted = 0
        composeRule.setContent {
            AuthShellTestContent(
                state = currentState,
                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
                onVerifyPin = { pin ->
                    pin.fill('\u0000')
                    submitted++
                    currentState = currentState.copy(pinVerificationBusy = true)
                },
            )
        }
        composeRule.onNodeWithText("PIN εφαρμογής").performTextInput("1234")
        composeRule.onNodeWithText("Ξεκλείδωμα με PIN").assertIsEnabled()
        composeRule.runOnIdle { currentState = currentState.copy(challengeId = 2L) }
        composeRule.onNodeWithText("Ξεκλείδωμα με PIN").assertIsNotEnabled()
        composeRule.onNodeWithText("PIN εφαρμογής").performTextInput("4321")
        composeRule.onNodeWithText("Ξεκλείδωμα με PIN").performClick()
        composeRule.onNodeWithText("Ξεκλείδωμα με PIN").assertIsNotEnabled()
        composeRule.onNodeWithText("PIN εφαρμογής").assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(1, submitted) }
        composeRule.runOnIdle { currentState = currentState.copy(pinVerificationBusy = false) }
        composeRule.onNodeWithText("Ξεκλείδωμα με PIN").assertIsNotEnabled()
    }

    @Test
    fun logoutTransitionImmediatelyHidesOfflineFinanceContent() {
        var currentState by mutableStateOf<AuthShellUiState>(
            AuthShellUiState.Ready(aal2Session(), offline = true),
        )
        composeRule.setContent {
            AuthShellTestContent(
                state = currentState,
                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
                readyContent = { Text("Ιδιωτικό οικονομικό περιεχόμενο") },
            )
        }

        composeRule.onNodeWithText("Ιδιωτικό οικονομικό περιεχόμενο").assertIsDisplayed()
        composeRule.runOnIdle { currentState = AuthShellUiState.Loading }
        composeRule.onNodeWithText("Ιδιωτικό οικονομικό περιεχόμενο").assertDoesNotExist()
        composeRule.runOnIdle { currentState = AuthShellUiState.Login() }
        composeRule.onNodeWithText("Σύνδεση στο MyFinHub").assertIsDisplayed()
        composeRule.onNodeWithText("Ιδιωτικό οικονομικό περιεχόμενο").assertDoesNotExist()
    }

    @Test
    fun firstSharedPinSetupRequiresMatchingValuesAndNeverLaunchesLocalBiometrics() {
        val gateway = FakeBiometricGateway(BiometricCapability.AVAILABLE)
        var state by mutableStateOf<AuthShellUiState>(AuthShellUiState.SharedLocked(
            aal2Session(), requiresSetup = true, setupAuthorized = true, challengeId = 1,
        ))
        var submissions = 0
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = state, onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { pin, confirmation -> pin.fill('\u0000'); confirmation.fill('\u0000') },
                    onVerifyPin = { it.fill('\u0000') }, onBiometricSuccess = {},
                    onPinFallbackRequested = {}, biometricGateway = gateway,
                    readyContent = { Text("Private finance") },
                    onConfigureSharedPin = { pin, confirmation ->
                        assertEquals("1234", pin.concatToString())
                        assertEquals("1234", confirmation.concatToString())
                        pin.fill('\u0000'); confirmation.fill('\u0000')
                        submissions++
                    },
                )
            }
        }
        composeRule.onNodeWithText("Ορισμός κοινού PIN").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Νέο κοινό PIN").performScrollTo().performTextInput("1234")
        composeRule.onNodeWithText("Επιβεβαίωση νέου PIN").performScrollTo().performTextInput("1234")
        composeRule.onNodeWithText("Ορισμός κοινού PIN").performScrollTo().assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, submissions)
            assertEquals(0, gateway.authenticateCalls)
            state = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true, challengeId = 2)
        }
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertIsDisplayed()
        composeRule.onNodeWithText("Ορισμός κοινού PIN").assertDoesNotExist()
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, gateway.authenticateCalls) }
    }

    @Test
    fun sharedBiometricEnrollmentSubmitsOnlyTheCommonPinAndDoesNotMountFinance() {
        var submissions = 0
        val gateway = FakeBiometricGateway(BiometricCapability.AVAILABLE)
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true, canEnrollBiometric = true),
                    onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { p, c -> p.fill('\u0000'); c.fill('\u0000') },
                    onVerifyPin = { it.fill('\u0000') }, onBiometricSuccess = {},
                    onPinFallbackRequested = {}, biometricGateway = gateway,
                    readyContent = { Text("Private finance") },
                    onEnrollSharedBiometric = {
                        assertEquals("1234", it.concatToString())
                        it.fill('\u0000')
                        submissions++
                    },
                )
            }
        }
        composeRule.onNodeWithText("Ξεκλείδωμα και ενεργοποίηση βιομετρικών").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").performScrollTo().performTextInput("1234")
        composeRule.onNodeWithText("Ξεκλείδωμα και ενεργοποίηση βιομετρικών").performScrollTo().assertIsEnabled().performClick()
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(1, submissions)
            assertEquals(0, gateway.authenticateCalls)
        }
    }

    @Test
    fun sharedBiometricAutoPromptStartsOnceButNeverUsesLocalBooleanResult() {
        var starts = 0
        val gateway = FakeBiometricGateway(BiometricCapability.AVAILABLE)
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true,
                        canUnlockBiometric = true, canEnrollBiometric = true),
                    onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { p, c -> p.fill('\u0000'); c.fill('\u0000') },
                    onVerifyPin = { it.fill('\u0000') }, onBiometricSuccess = {},
                    onPinFallbackRequested = {}, biometricGateway = gateway,
                    readyContent = { Text("Private finance") },
                    onBeginSharedBiometric = { starts++ },
                )
            }
        }
        composeRule.runOnIdle { assertEquals(1, starts); assertEquals(0, gateway.authenticateCalls) }
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertExists()
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.onNodeWithText("Ξεκλείδωμα με βιομετρικά").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(2, starts); assertEquals(0, gateway.authenticateCalls) }
    }

    @Test
    fun sharedLockAndRecoveryNeverMountPrivateFinanceUntilExplicitReady() {
        var currentState by mutableStateOf<AuthShellUiState>(
            AuthShellUiState.SharedLocked(aal2Session()),
        )
        var retryRequests = 0
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = currentState,
                    onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { pin, confirmation -> pin.fill('\u0000'); confirmation.fill('\u0000') },
                    onVerifyPin = { it.fill('\u0000') },
                    onBiometricSuccess = {},
                    onPinFallbackRequested = {},
                    readyContent = { Text("Private finance after shared unlock") },
                    biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
                    onRetrySharedLock = { retryRequests++ },
                )
            }
        }
        composeRule.onNodeWithText("Κοινό PIN MyFinHub").assertIsDisplayed()
        composeRule.onNodeWithText("Private finance after shared unlock").assertDoesNotExist()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertDoesNotExist()
        composeRule.onNodeWithText("Νέος έλεγχος προστασίας").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, retryRequests)
            currentState = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true)
        }
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertIsDisplayed()
        composeRule.onNodeWithText("Ξέχασα το κοινό PIN").performScrollTo().performClick()
        composeRule.onNodeWithText("Αλλαγή κοινού PIN").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Κωδικός TOTP").assertExists()
        composeRule.onNodeWithText("Private finance after shared unlock").assertDoesNotExist()
        composeRule.onNodeWithText("Επιστροφή στο PIN").performScrollTo().performClick()
        composeRule.runOnIdle {
            currentState = AuthShellUiState.SharedLocked(aal2Session(), requiresPin = true,
                message = "Το κοινό PIN άλλαξε. Ξεκλείδωσε με το νέο PIN.")
        }
        composeRule.onNodeWithText("Private finance after shared unlock").assertDoesNotExist()
        composeRule.runOnIdle { currentState = AuthShellUiState.Ready(aal2Session()) }
        composeRule.onNodeWithText("Private finance after shared unlock").assertIsDisplayed()
        composeRule.runOnIdle { currentState = AuthShellUiState.SharedLocked(aal2Session()) }
        composeRule.onNodeWithText("Private finance after shared unlock").assertDoesNotExist()
    }

    private fun aal1Session() = AuthSession(
        accessToken = "synthetic-aal1",
        refreshToken = "synthetic-refresh",
        expiresAtEpochSeconds = 99_999,
        userId = "synthetic-owner",
        assuranceLevel = AssuranceLevel.AAL1,
    )

    private fun aal2Session() = aal1Session().copy(assuranceLevel = AssuranceLevel.AAL2)
}

@androidx.compose.runtime.Composable
private fun AuthShellTestContent(
    state: AuthShellUiState,
    biometricGateway: BiometricGateway,
    onPinFallbackRequested: () -> Unit = {},
    onBiometricSuccess: () -> Unit = {},
    onVerifyPin: (CharArray) -> Unit = { it.fill('\u0000') },
    readyContent: @Composable () -> Unit = {},
) {
    MyFinHubTheme {
        AuthShellScreen(
            state = state,
            onSignIn = { _, password -> password.fill('\u0000') },
            onSubmitTotp = { code -> code.fill('\u0000') },
            onEnrollPin = { pin, confirmation ->
                pin.fill('\u0000')
                confirmation.fill('\u0000')
            },
            onVerifyPin = onVerifyPin,
            onBiometricSuccess = onBiometricSuccess,
            onPinFallbackRequested = onPinFallbackRequested,
            readyContent = readyContent,
            biometricGateway = biometricGateway,
        )
    }
}

private class FakeBiometricGateway(
    private val capability: BiometricCapability,
    private val result: BiometricResult = BiometricResult.Cancelled,
) : BiometricGateway {
    var authenticateCalls: Int = 0
        private set

    override fun capability(context: Context): BiometricCapability = capability

    override fun authenticate(activity: FragmentActivity, callback: (BiometricResult) -> Unit) {
        authenticateCalls += 1
        callback(result)
    }
}

private class DeferredBiometricGateway : BiometricGateway {
    val callbacks = mutableListOf<(BiometricResult) -> Unit>()
    var cancelCalls = 0
        private set

    override fun capability(context: Context) = BiometricCapability.AVAILABLE

    override fun authenticate(activity: FragmentActivity, callback: (BiometricResult) -> Unit) {
        callbacks += callback
    }

    override fun cancelAuthentication() {
        cancelCalls++
    }
}

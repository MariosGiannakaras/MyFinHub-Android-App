package app.myfinhub.android

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.InterceptPlatformTextInput
import kotlinx.coroutines.awaitCancellation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performTextReplacement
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
import app.myfinhub.android.feature.auth.strongBiometricEnrollmentIntent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AuthShellTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<AuthTestActivity>()

    @Test
    fun localBiometricSettingsAreAvailableWithoutAnyServerEnrollment() {
        val gateway = FakeBiometricGateway(BiometricCapability.NOT_ENROLLED)
        composeRule.setContent {
            AuthShellTestContent(
                state = AuthShellUiState.Locked(aal2Session(), true, PinAttemptStatus(true, 5)),
                biometricGateway = gateway, readyContent = { Text("Private finance") },
            )
        }
        composeRule.onNodeWithTag("local_biometric_settings").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("PIN εφαρμογής").assertExists()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertDoesNotExist()
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, gateway.authenticateCalls) }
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
            state = AuthShellUiState.Locked(aal2Session(), true, PinAttemptStatus(true, 5))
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
    fun compactHeightLargeFontLoginKeepsFieldsAndSignInReachable() {
        var calls = 0
        var submittedEmail: String? = null
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MyFinHubTheme {
                    // A fixed child viewport is not the Android window: do not
                    // apply a real full-window IME inset to this synthetic box.
                    InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                        Box(Modifier.fillMaxWidth().height(412.dp)) {
                            AuthShellScreen(
                                state = AuthShellUiState.Login(),
                                onSignIn = { email, password ->
                                    calls++
                                    submittedEmail = email
                                    assertEquals("synthetic-secret", password.concatToString())
                                    password.fill('\u0000')
                                },
                                onSubmitTotp = { it.fill('\u0000') },
                                onEnrollPin = { pin, confirmation ->
                                    pin.fill('\u0000')
                                    confirmation.fill('\u0000')
                                },
                                onVerifyPin = { it.fill('\u0000') },
                                onBiometricSuccess = {},
                                onPinFallbackRequested = {},
                                readyContent = { error("Login must not expose ready content") },
                                biometricGateway = FakeBiometricGateway(BiometricCapability.UNAVAILABLE),
                            )
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithText("Smart. Clear. In Control.").assertDoesNotExist()
        composeRule.onNodeWithText("Σύνδεση").performScrollTo()
            .assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText("Email").performScrollTo()
            .assertIsDisplayed().performTextReplacement("synthetic@example.invalid")
        composeRule.onNodeWithText("Κωδικός").performScrollTo()
            .assertIsDisplayed().performTextReplacement("synthetic-secret")
        composeRule.onNodeWithText("Σύνδεση").performScrollTo()
            .assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, calls)
            assertEquals("synthetic@example.invalid", submittedEmail)
        }
        composeRule.onNodeWithText("Σύνδεση").assertIsNotEnabled()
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
    fun localPinEnrollmentCollectsConfirmedIndependentPinWithoutMountingFinance() {
        var received: Pair<String, String>? = null
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = AuthShellUiState.PinEnrollment(aal2Session()),
                    onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { pin, confirmation ->
                        received = pin.concatToString() to confirmation.concatToString()
                        pin.fill('\u0000'); confirmation.fill('\u0000')
                    },
                    onVerifyPin = { it.fill('\u0000') }, onBiometricSuccess = {},
                    onPinFallbackRequested = {}, readyContent = { Text("Private finance") },
                )
            }
        }
        composeRule.onNodeWithText("Τοπικό PIN").assertExists()
        composeRule.onNodeWithText("Αποθήκευση PIN").assertIsNotEnabled()
        composeRule.onNodeWithText("PIN", substring = false).performTextInput("123456")
        composeRule.onNodeWithText("Επιβεβαίωση PIN").performTextInput("123456")
        composeRule.onNodeWithText("Αποθήκευση PIN").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals("123456" to "123456", received) }
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertDoesNotExist()
    }

    @Test
    fun backendUnavailableNeverAsksForSharedPinOrMountsFinance() {
        var state by mutableStateOf<AuthShellUiState>(AuthShellUiState.NativeUnavailable(
            aal2Session(), "Η ασφαλής πρόσβαση του Android δεν είναι διαθέσιμη.",
        ))
        var retry = 0
        var logout = 0
        composeRule.setContent {
            MyFinHubTheme {
                AuthShellScreen(
                    state = state, onSignIn = { _, password -> password.fill('\u0000') },
                    onSubmitTotp = { it.fill('\u0000') },
                    onEnrollPin = { pin, confirmation -> pin.fill('\u0000'); confirmation.fill('\u0000') },
                    onVerifyPin = { it.fill('\u0000') }, onBiometricSuccess = {},
                    onPinFallbackRequested = {}, readyContent = { Text("Private finance") },
                    onRetryLocalUnlock = { retry++ }, onLogout = { logout++ },
                )
            }
        }
        composeRule.onNodeWithText("Δοκίμασε ξανά").performClick()
        composeRule.runOnIdle { assertEquals(1, retry) }
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
        composeRule.onNodeWithText("Κοινό PIN (4 ψηφία)").assertDoesNotExist()
        composeRule.runOnIdle {
            state = AuthShellUiState.NativeUnavailable(aal2Session(), "Ορισμός τοπικού PIN μετά από νέα σύνδεση.", requiresSignIn = true)
        }
        composeRule.onNodeWithText("Δοκίμασε ξανά").assertDoesNotExist()
        composeRule.onNodeWithText("Σύνδεση ξανά").performClick()
        composeRule.runOnIdle { assertEquals(1, logout) }
        composeRule.onNodeWithText("Private finance").assertDoesNotExist()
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

package app.myfinhub.android.feature.auth

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.autofill.AutofillManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import app.myfinhub.android.core.security.SharedBiometricPrompt
import java.security.Signature
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.myfinhub.android.core.security.AndroidBiometricGateway
import app.myfinhub.android.core.security.BiometricCapability
import app.myfinhub.android.core.security.BiometricGateway
import app.myfinhub.android.core.security.BiometricResult
import app.myfinhub.android.designsystem.MyFinHubBrandMark
import app.myfinhub.android.designsystem.MyFinHubBrandMode
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubOutlinedAction
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.designsystem.MyFinHubPrimaryAction
import app.myfinhub.android.designsystem.MyFinHubSpacing
import kotlinx.coroutines.delay

@Composable
fun AuthShellScreen(
    state: AuthShellUiState,
    onSignIn: (String, CharArray) -> Unit,
    onSubmitTotp: (CharArray) -> Unit,
    onEnrollPin: (CharArray, CharArray) -> Unit,
    onVerifyPin: (CharArray) -> Unit,
    onBiometricSuccess: () -> Unit,
    onPinFallbackRequested: () -> Unit,
    readyContent: @Composable () -> Unit,
    biometricGateway: BiometricGateway = remember { AndroidBiometricGateway() },
    onRetrySharedLock: () -> Unit = {},
    onVerifySharedPin: (CharArray) -> Unit = { it.fill('\u0000') },
    onRecoverSharedPin: (String, CharArray, CharArray, CharArray) -> Unit = { _, password, code, pin ->
        password.fill('\u0000'); code.fill('\u0000'); pin.fill('\u0000')
    },
    onSharedLogout: () -> Unit = {},
    onConfigureSharedPin: (CharArray, CharArray) -> Unit = { pin, confirmation ->
        pin.fill('\u0000'); confirmation.fill('\u0000')
    },
    onConfigurePinAndBiometrics: (CharArray, CharArray) -> Unit = { pin, confirmation ->
        pin.fill('\u0000'); confirmation.fill('\u0000')
    },
    onEnrollSharedBiometric: (CharArray) -> Unit = { it.fill('\u0000') },
    onBeginSharedBiometric: () -> Unit = {},
    onFinishSharedBiometric: (SharedBiometricPrompt, Signature?) -> Unit = { _, _ -> },
) {
    // A common app PIN or TOTP is not the account password. Do not send it to
    // an autofill provider or trigger a password-save prompt on lock exit.
    if (!LocalInspectionMode.current && (state is AuthShellUiState.SharedLocked ||
            state is AuthShellUiState.Locked || state is AuthShellUiState.PinEnrollment ||
            state is AuthShellUiState.Mfa)) {
        ProtectUnlockSecretAutofill()
    }
    when (state) {
        AuthShellUiState.Loading -> LoadingScreen()
        is AuthShellUiState.Unconfigured -> AuthMessageScreen(
            title = "Η εφαρμογή δεν είναι έτοιμη",
            message = state.message,
        )
        is AuthShellUiState.Login -> LoginScreen(state.message, onSignIn)
        is AuthShellUiState.Mfa -> MfaScreen(state.message, onSubmitTotp)
        is AuthShellUiState.PinEnrollment -> key(state.session) {
            PinEnrollmentScreen(state.message, onEnrollPin)
        }
        is AuthShellUiState.Locked -> LockedScreen(
            state = state,
            gateway = biometricGateway,
            onBiometricSuccess = onBiometricSuccess,
            onPinFallbackRequested = onPinFallbackRequested,
            onVerifyPin = onVerifyPin,
        )
        is AuthShellUiState.SharedLocked -> key(state.session, state.challengeId) {
            SharedLockedScreen(
                state, onRetrySharedLock, onVerifySharedPin, onRecoverSharedPin, onSharedLogout,
                onConfigureSharedPin, onConfigurePinAndBiometrics, onEnrollSharedBiometric,
                onBeginSharedBiometric, onFinishSharedBiometric,
            )
        }
        is AuthShellUiState.Ready -> readyContent()
    }
}

@Composable
private fun ProtectUnlockSecretAutofill() {
    val view = LocalView.current
    // Compose owns the importance of its inner AndroidComposeView and can
    // report YES even when we set NO on it. Exclude its stable hosting
    // ViewGroup instead, which also excludes the virtual text descendants.
    val host = view.parent as? View ?: view
    DisposableEffect(host) {
        val previous = host.importantForAutofill
        val manager = runCatching { host.context.getSystemService(AutofillManager::class.java) }.getOrNull()
        runCatching { manager?.cancel() }
        host.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        onDispose {
            runCatching { manager?.cancel() }
            host.importantForAutofill = previous
        }
    }
}

internal fun strongBiometricEnrollmentIntent(): Intent =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(
            Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
        )
    } else Intent(Settings.ACTION_SECURITY_SETTINGS)

@Composable
private fun SharedLockedScreen(
    state: AuthShellUiState.SharedLocked,
    onRetry: () -> Unit,
    onVerify: (CharArray) -> Unit,
    onRecover: (String, CharArray, CharArray, CharArray) -> Unit,
    onLogout: () -> Unit,
    onConfigure: (CharArray, CharArray) -> Unit,
    onConfigureAndEnroll: (CharArray, CharArray) -> Unit,
    onEnroll: (CharArray) -> Unit,
    onBeginBiometric: () -> Unit,
    onFinishBiometric: (SharedBiometricPrompt, Signature?) -> Unit,
) {
    var settingsError by remember { mutableStateOf(false) }
    val biometricSettings =
        if (state.biometricUnavailable == SharedBiometricUnavailable.DEVICE_NOT_ENROLLED &&
            !LocalInspectionMode.current) {
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                // A stopped host already starts a fresh challenge on foreground return.
                // Otherwise recheck the same challenge after the explicit Settings visit.
                onRetry()
            }
        } else null
    var pin by remember(state.session) { mutableStateOf("") }
    var recovery by remember(state.session) { mutableStateOf(false) }
    var email by remember(state.session) { mutableStateOf("") }
    var password by remember(state.session) { mutableStateOf("") }
    var code by remember(state.session) { mutableStateOf("") }
    var newPin by remember(state.session) { mutableStateOf("") }
    var confirmation by remember(state.session) { mutableStateOf("") }
    var retryRemaining by remember(state.retryAfterMillis, state.busy) { mutableStateOf(state.retryAfterMillis) }
    LaunchedEffect(state.retryAfterMillis, state.busy) {
        while (retryRemaining > 0) {
            delay(minOf(1_000L, retryRemaining))
            retryRemaining = (retryRemaining - 1_000L).coerceAtLeast(0)
        }
    }
    var autoPromptAttempted by remember(state.challengeId) { mutableStateOf(false) }
    LaunchedEffect(state.canUnlockBiometric, state.busy, retryRemaining, recovery) {
        if (!autoPromptAttempted && state.canUnlockBiometric && !state.busy &&
            retryRemaining == 0L && !recovery) {
            autoPromptAttempted = true
            pin = ""
            onBeginBiometric()
        }
    }
    state.biometricPrompt?.let { request ->
        SharedBiometricPromptHost(request, onFinishBiometric)
    }
    fun clearRecovery() {
        email = ""; password = ""; code = ""; newPin = ""; confirmation = ""
    }
    AuthSurface {
        Text("Κοινό PIN MyFinHub", style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() })
        Text(
            when {
                state.requiresSetup -> "Όρισε ένα τετραψήφιο PIN για το MyFinHub σε όλες τις συσκευές."
                state.requiresPin -> "Χρησιμοποίησε το ίδιο PIN που έχεις ορίσει στο MyFinHub."
                else -> "Απαιτείται έλεγχος της κοινής προστασίας πριν εμφανιστούν οικονομικά δεδομένα."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
        } else if (state.requiresSetup && state.setupAuthorized) {
            SharedPinField("Νέο κοινό PIN", newPin) { newPin = it }
            SharedPinField("Επιβεβαίωση νέου PIN", confirmation) { confirmation = it }
            MyFinHubPrimaryAction(
                label = "Ορισμός κοινού PIN",
                onClick = {
                    val submitted = newPin.toCharArray()
                    val confirmed = confirmation.toCharArray()
                    clearRecovery()
                    onConfigure(submitted, confirmed)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = newPin.length == 4 && newPin == confirmation,
                icon = null,
            )
            if (state.canEnrollBiometric) {
                MyFinHubOutlinedAction(
                    label = "Ορισμός PIN και βιομετρικών",
                    onClick = {
                        val submitted = newPin.toCharArray()
                        val confirmed = confirmation.toCharArray()
                        clearRecovery()
                        onConfigureAndEnroll(submitted, confirmed)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = newPin.length == 4 && newPin == confirmation,
                    icon = null,
                )
            }
        } else if (state.requiresPin && !recovery) {
            if (state.canUnlockBiometric) {
                MyFinHubPrimaryAction(
                    label = "Ξεκλείδωμα με βιομετρικά",
                    onClick = { autoPromptAttempted = true; pin = ""; onBeginBiometric() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = retryRemaining == 0L,
                    icon = null,
                )
            }
            SharedPinField("Κοινό PIN (4 ψηφία)", pin) { pin = it }
            if (retryRemaining > 0) Text("Δοκίμασε ξανά σε ${formatRetrySeconds(retryRemaining)}.", color = MaterialTheme.colorScheme.error)
            MyFinHubPrimaryAction(
                label = "Ξεκλείδωμα",
                onClick = {
                    val chars = pin.toCharArray()
                    pin = ""
                    onVerify(chars)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = pin.length == 4 && retryRemaining == 0L,
                icon = null,
            )
            if (state.canEnrollBiometric && !state.canUnlockBiometric) {
                MyFinHubOutlinedAction(
                    label = "Ξεκλείδωμα και ενεργοποίηση βιομετρικών",
                    onClick = {
                        val chars = pin.toCharArray()
                        pin = ""
                        onEnroll(chars)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = pin.length == 4 && retryRemaining == 0L,
                    icon = null,
                )
            }
            MyFinHubOutlinedAction(
                label = "Ξέχασα το κοινό PIN",
                onClick = { pin = ""; recovery = true },
                modifier = Modifier.fillMaxWidth(),
                icon = null,
            )
        } else if (state.requiresPin && recovery) {
            Text("Ανάκτηση με νέο έλεγχο email, κωδικού και TOTP. Θα ακυρωθούν τα προηγούμενα ξεκλειδώματα.")
            MyFinHubOutlinedField(
                value = email, onValueChange = { email = it.take(254) }, label = "Email",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            MyFinHubOutlinedField(
                value = password, onValueChange = { password = it.take(512) }, label = "Κωδικός λογαριασμού",
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            )
            MyFinHubOutlinedField(
                value = code, onValueChange = { code = it.filter { c -> c in '0'..'9' }.take(6) },
                label = "Κωδικός TOTP",
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
            )
            SharedPinField("Νέο κοινό PIN", newPin) { newPin = it }
            SharedPinField("Επιβεβαίωση νέου PIN", confirmation) { confirmation = it }
            MyFinHubPrimaryAction(
                label = "Αλλαγή κοινού PIN",
                onClick = {
                    val submittedEmail = email
                    val submittedPassword = password.toCharArray()
                    val submittedCode = code.toCharArray()
                    val submittedPin = newPin.toCharArray()
                    clearRecovery()
                    recovery = false
                    onRecover(submittedEmail, submittedPassword, submittedCode, submittedPin)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = email.isNotBlank() && password.length >= 8 && code.length == 6 &&
                    newPin.length == 4 && newPin == confirmation,
                icon = null,
            )
            MyFinHubOutlinedAction(
                label = "Επιστροφή στο PIN", onClick = { clearRecovery(); recovery = false },
                modifier = Modifier.fillMaxWidth(), icon = null,
            )
        }
        if (!state.busy && !recovery && (state.requiresPin || state.requiresSetup)) {
            state.biometricUnavailable?.let { reason ->
                Text(
                    when (reason) {
                        SharedBiometricUnavailable.DEVICE_NOT_ENROLLED ->
                            "Δεν έχει οριστεί ισχυρό βιομετρικό στη συσκευή."
                        SharedBiometricUnavailable.DEVICE_UNAVAILABLE ->
                            "Τα ισχυρά βιομετρικά δεν είναι διαθέσιμα στη συσκευή."
                        SharedBiometricUnavailable.SERVER_UNAVAILABLE ->
                            "Τα βιομετρικά δεν είναι διαθέσιμα από το MyFinHub. Χρησιμοποίησε το κοινό PIN."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("shared_biometric_unavailable"),
                )
                if (reason == SharedBiometricUnavailable.DEVICE_NOT_ENROLLED) {
                    MyFinHubOutlinedAction(
                        label = "Ρυθμίσεις βιομετρικών Android",
                        onClick = {
                            pin = ""; clearRecovery(); settingsError = false
                            val launcher = biometricSettings
                            if (launcher == null) settingsError = true
                            else try { launcher.launch(strongBiometricEnrollmentIntent()) }
                            catch (_: Exception) {
                                try { launcher.launch(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                                catch (_: Exception) { settingsError = true }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("shared_biometric_settings"),
                        icon = null,
                    )
                }
            }
            if (settingsError) ErrorMessage("Άνοιξε τις ρυθμίσεις ασφαλείας Android χειροκίνητα.")
        }
        state.message?.let { ErrorMessage(it) }
        if (!state.busy && !recovery) {
            MyFinHubOutlinedAction(
                label = "Νέος έλεγχος προστασίας", onClick = { pin = ""; clearRecovery(); onRetry() },
                modifier = Modifier.fillMaxWidth(), icon = null,
            )
        }
        if (!state.busy) {
            MyFinHubOutlinedAction(
                label = "Αποσύνδεση", onClick = { pin = ""; clearRecovery(); onLogout() },
                modifier = Modifier.fillMaxWidth(), icon = null,
            )
        }
    }
}

/** A strong-biometric result must return the exact initialized signing CryptoObject. */
@Composable
private fun SharedBiometricPromptHost(
    request: SharedBiometricPrompt,
    onFinish: (SharedBiometricPrompt, Signature?) -> Unit,
) {
    val activity = LocalActivity.current as? FragmentActivity
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(activity, lifecycle, request) {
        var active = true
        var prompt: BiometricPrompt? = null
        fun finish(signature: Signature?) {
            if (!active) return
            active = false
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) onFinish(request, signature)
        }
        try {
            if (activity == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                finish(null)
            } else {
                val createdPrompt = BiometricPrompt(activity, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                        finish(result.cryptoObject?.signature)

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(null)
                })
                prompt = createdPrompt
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(if (request.enrollment) "Ενεργοποίηση βιομετρικών" else "Ξεκλείδωμα MyFinHub")
                    .setSubtitle("Επαλήθευση με το κοινό PIN του MyFinHub")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .setNegativeButtonText(if (request.enrollment) "Παράλειψη" else "Χρήση PIN")
                    .build()
                createdPrompt.authenticate(info, BiometricPrompt.CryptoObject(request.signature))
            }
        } catch (_: Exception) { finish(null) }
        onDispose {
            active = false
            try { prompt?.cancelAuthentication() } catch (_: Exception) { /* Stale callback is ignored. */ }
        }
    }
}

@Composable
private fun SharedPinField(label: String, value: String, onValueChange: (String) -> Unit) {
    MyFinHubOutlinedField(
        value = value,
        onValueChange = { onValueChange(it.filter { c -> c in '0'..'9' }.take(4)) },
        label = label,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
    )
}

@Composable
private fun LoadingScreen() {
    AuthSurface {
        Text("MyFinHub", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text("Έλεγχος ασφαλούς συνεδρίας…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun AuthMessageScreen(title: String, message: String) {
    AuthSurface {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LoginScreen(
    message: String?,
    onSignIn: (String, CharArray) -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AuthSurface {
        Text("Σύνδεση στο MyFinHub", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        MyFinHubOutlinedField(
            value = email,
            onValueChange = { email = it },
            label = "Email",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
        MyFinHubOutlinedField(
            value = password,
            onValueChange = { password = it },
            label = "Κωδικός",
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
        )
        message?.let { ErrorMessage(it) }
        MyFinHubPrimaryAction(
            label = "Σύνδεση",
            onClick = {
                val chars = password.toCharArray()
                password = ""
                onSignIn(email, chars)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = email.isNotBlank() && password.isNotEmpty(),
            icon = null,
        )
    }
}

@Composable
private fun MfaScreen(
    message: String?,
    onSubmitTotp: (CharArray) -> Unit,
) {
    var code by remember { mutableStateOf("") }

    AuthSurface {
        Text("Επαλήθευση λογαριασμού", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text("Άνοιξε την εφαρμογή επαλήθευσης και πληκτρολόγησε τον εξαψήφιο κωδικό.")
        MyFinHubOutlinedField(
            value = code,
            onValueChange = { value -> code = value.filter(Char::isDigit).take(6) },
            label = "Εξαψήφιος κωδικός",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
            visualTransformation = PasswordVisualTransformation(),
        )
        message?.let { ErrorMessage(it) }
        MyFinHubPrimaryAction(
            label = "Επαλήθευση",
            onClick = {
                val chars = code.toCharArray()
                code = ""
                onSubmitTotp(chars)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = code.length == 6,
            icon = null,
        )
    }
}

@Composable
private fun PinEnrollmentScreen(
    message: String?,
    onEnrollPin: (CharArray, CharArray) -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }

    AuthSurface {
        Text("Τοπικό PIN", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(
            "Διάλεξε 4–12 ψηφία. Το PIN ξεκλειδώνει μόνο αυτή την εφαρμογή και χρησιμοποιείται όταν δεν είναι διαθέσιμα τα βιομετρικά.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PinField("PIN", pin, ImeAction.Next) { pin = it }
        PinField("Επιβεβαίωση PIN", confirmation, ImeAction.Done) { confirmation = it }
        message?.let { ErrorMessage(it) }
        MyFinHubPrimaryAction(
            label = "Αποθήκευση PIN",
            onClick = {
                val first = pin.toCharArray()
                val second = confirmation.toCharArray()
                pin = ""
                confirmation = ""
                onEnrollPin(first, second)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = pin.length >= 4 && confirmation.length >= 4,
            icon = null,
        )
    }
}

@Composable
private fun LockedScreen(
    state: AuthShellUiState.Locked,
    gateway: BiometricGateway,
    onBiometricSuccess: () -> Unit,
    onPinFallbackRequested: () -> Unit,
    onVerifyPin: (CharArray) -> Unit,
) {
    val activity = LocalActivity.current as? FragmentActivity
    val capability = activity?.let(gateway::capability) ?: BiometricCapability.UNAVAILABLE
    val lifecycle = if (activity != null) LocalLifecycleOwner.current.lifecycle else null
    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true)
    }
    val promptGate = remember(state.session, state.challengeId, activity, gateway) { LocalUnlockAttemptGate() }
    var promptAttempted by remember(promptGate) { mutableStateOf(false) }
    var promptBusy by remember(promptGate) { mutableStateOf(false) }
    var biometricMessage by remember(promptGate) { mutableStateOf<String?>(null) }
    var pin by remember(state.session, state.challengeId) { mutableStateOf("") }

    fun cancelPrompt() {
        if (promptGate.invalidate()) gateway.cancelAuthentication()
        promptBusy = false
    }

    DisposableEffect(lifecycle, promptGate) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> foreground = true
                Lifecycle.Event.ON_STOP -> {
                    foreground = false
                    pin = ""
                    biometricMessage = null
                    cancelPrompt()
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            cancelPrompt()
        }
    }

    fun handleBiometricFailure() {
        biometricMessage = "Δεν ολοκληρώθηκαν τα βιομετρικά. Δοκίμασε ξανά ή χρησιμοποίησε το PIN."
        onPinFallbackRequested()
    }

    fun showBiometricPrompt() {
        val host = activity ?: return
        if (!foreground || lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true ||
            state.pinVerificationBusy) return
        if (capability != BiometricCapability.AVAILABLE) {
            onPinFallbackRequested()
            return
        }
        val attempt = promptGate.begin() ?: return
        promptAttempted = true
        promptBusy = true
        biometricMessage = null
        pin = ""
        try {
            gateway.authenticate(host) { result ->
                if (!promptGate.finish(attempt)) return@authenticate
                promptBusy = false
                if (!foreground || lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true) return@authenticate
                when (result) {
                    BiometricResult.Success -> onBiometricSuccess()
                    BiometricResult.PinFallbackRequested -> onPinFallbackRequested()
                    BiometricResult.Cancelled -> Unit
                    is BiometricResult.Error -> handleBiometricFailure()
                }
            }
        } catch (_: Exception) {
            if (promptGate.finish(attempt)) {
                promptBusy = false
                if (foreground) handleBiometricFailure()
            }
        }
    }

    LaunchedEffect(promptGate, foreground, capability, state.showPin, state.pinVerificationBusy) {
        if (!promptAttempted && foreground && capability == BiometricCapability.AVAILABLE &&
            !state.showPin && !state.pinVerificationBusy) {
            showBiometricPrompt()
        }
    }

    var retryRemainingMillis by remember(state.pinStatus.retryAfterMillis) {
        mutableStateOf(state.pinStatus.retryAfterMillis)
    }
    LaunchedEffect(state.pinStatus.retryAfterMillis) {
        retryRemainingMillis = state.pinStatus.retryAfterMillis
        while (retryRemainingMillis > 0L) {
            delay(minOf(1_000L, retryRemainingMillis))
            retryRemainingMillis = (retryRemainingMillis - 1_000L).coerceAtLeast(0L)
        }
    }
    val pinAllowedNow = state.pinStatus.allowed || retryRemainingMillis <= 0L
    AuthSurface {
        Text("Το MyFinHub είναι κλειδωμένο", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(
            "Ξεκλείδωσε την εφαρμογή με βιομετρικά ή με το τοπικό PIN.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (capability == BiometricCapability.AVAILABLE) {
            MyFinHubPrimaryAction(
                label = "Ξεκλείδωμα με βιομετρικά",
                onClick = ::showBiometricPrompt,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.pinVerificationBusy,
                busy = promptBusy,
                icon = null,
            )
        }
        biometricMessage?.let { ErrorMessage(it) }
        if (capability != BiometricCapability.AVAILABLE || state.showPin) {
            PinField("PIN εφαρμογής", pin, ImeAction.Done,
                enabled = !state.pinVerificationBusy && !promptBusy) { pin = it }
            state.message?.let { ErrorMessage(it) }
            if (!pinAllowedNow) {
                Text(
                    "Πολλές αποτυχημένες προσπάθειες. Δοκίμασε ξανά σε ${formatRetrySeconds(retryRemainingMillis)}.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            MyFinHubPrimaryAction(
                label = "Ξεκλείδωμα με PIN",
                onClick = {
                    val chars = pin.toCharArray()
                    pin = ""
                    onVerifyPin(chars)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = pin.length >= 4 && pinAllowedNow && !promptBusy,
                busy = state.pinVerificationBusy,
                icon = null,
            )
        } else {
            MyFinHubOutlinedAction(
                label = "Χρήση PIN",
                onClick = { cancelPrompt(); onPinFallbackRequested() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.pinVerificationBusy,
            )
        }
    }
}

@Composable
private fun PinField(
    label: String,
    value: String,
    imeAction: ImeAction,
    enabled: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    MyFinHubOutlinedField(
        value = value,
        enabled = enabled,
        onValueChange = { next -> onValueChange(next.filter(Char::isDigit).take(12)) },
        label = label,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.NumberPassword,
            imeAction = imeAction,
        ),
        visualTransformation = PasswordVisualTransformation(),
    )
}

@Composable
private fun ErrorMessage(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun AuthSurface(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(
                horizontal = MyFinHubSpacing.xl,
                vertical = MyFinHubSpacing.xxl,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = MyFinHubDesignMetrics.authContentMaxWidth)
                    .imePadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
            ) {
                MyFinHubBrandMark(
                    mode = MyFinHubBrandMode.Lockup,
                    iconSize = MyFinHubDesignMetrics.authBrandMarkSize,
                    subtitle = "Smart. Clear. In Control.",
                )
                content()
            }
        }
    }
}

internal fun formatRetrySeconds(retryAfterMillis: Long): String {
    val seconds = ((retryAfterMillis.coerceAtLeast(0L) + 999L) / 1_000L).coerceAtLeast(1L)
    return if (seconds == 1L) "1 δευτερόλεπτο" else "$seconds δευτερόλεπτα"
}

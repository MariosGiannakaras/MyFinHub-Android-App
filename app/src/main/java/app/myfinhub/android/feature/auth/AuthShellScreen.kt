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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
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
    onRetryLocalUnlock: () -> Unit = {},
    onLogout: () -> Unit = {},
    onResetLocalPin: () -> Unit = {},
) {
    // A local app PIN or TOTP is not the account password. Do not send it to
    // an autofill provider or trigger a password-save prompt on lock exit.
    if (!LocalInspectionMode.current && (state is AuthShellUiState.NativeUnavailable ||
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
            onResetLocalPin = onResetLocalPin,
        )
        is AuthShellUiState.NativeUnavailable -> key(state.session) {
            AuthSurface {
                Text("Ασφαλής πρόσβαση", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(state.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!state.requiresSignIn) MyFinHubPrimaryAction(
                    label = "Δοκίμασε ξανά", onClick = onRetryLocalUnlock,
                    modifier = Modifier.fillMaxWidth(), icon = null,
                )
                MyFinHubOutlinedAction(
                    label = "Σύνδεση ξανά", onClick = onLogout, modifier = Modifier.fillMaxWidth(),
                )
            }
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
    onResetLocalPin: () -> Unit,
) {
    val activity = LocalActivity.current as? FragmentActivity
    var capabilityRefresh by remember(activity) { mutableStateOf(0) }
    val capability = remember(activity, gateway, capabilityRefresh) {
        activity?.let(gateway::capability) ?: BiometricCapability.UNAVAILABLE
    }
    var biometricSettingsError by remember { mutableStateOf(false) }
    val settingsLauncher = if (!LocalInspectionMode.current) {
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { capabilityRefresh++ }
    } else null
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
                Lifecycle.Event.ON_START -> { foreground = true; capabilityRefresh++ }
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
        if (capability == BiometricCapability.NOT_ENROLLED && settingsLauncher != null) {
            MyFinHubOutlinedAction(
                label = "Ρύθμιση βιομετρικών συσκευής",
                onClick = {
                    biometricSettingsError = false
                    try { settingsLauncher.launch(strongBiometricEnrollmentIntent()) }
                    catch (_: Exception) {
                        try { settingsLauncher.launch(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                        catch (_: Exception) { biometricSettingsError = true }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("local_biometric_settings"),
            )
            if (biometricSettingsError) ErrorMessage("Άνοιξε τις ρυθμίσεις ασφαλείας της συσκευής.")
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
            if (state.message != null || !pinAllowedNow) {
                MyFinHubOutlinedAction(
                    label = "Ξέχασα το PIN", onClick = onResetLocalPin,
                    modifier = Modifier.fillMaxWidth(), enabled = !state.pinVerificationBusy && !promptBusy,
                )
            }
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
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compactHeight = maxHeight < 480.dp
            Box(
                modifier = Modifier.fillMaxSize().padding(
                    horizontal = MyFinHubSpacing.xl,
                    vertical = if (compactHeight) MyFinHubSpacing.sm else MyFinHubSpacing.xxl,
                ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = MyFinHubDesignMetrics.authContentMaxWidth)
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(
                        if (compactHeight) MyFinHubSpacing.sm else MyFinHubSpacing.md,
                    ),
                ) {
                    MyFinHubBrandMark(
                        mode = MyFinHubBrandMode.Lockup,
                        iconSize = if (compactHeight) MyFinHubDesignMetrics.brandMarkDefaultSize
                            else MyFinHubDesignMetrics.authBrandMarkSize,
                        subtitle = if (compactHeight) null else "Smart. Clear. In Control.",
                    )
                    content()
                }
            }
        }
    }
}

internal fun formatRetrySeconds(retryAfterMillis: Long): String {
    val seconds = ((retryAfterMillis.coerceAtLeast(0L) + 999L) / 1_000L).coerceAtLeast(1L)
    return if (seconds == 1L) "1 δευτερόλεπτο" else "$seconds δευτερόλεπτα"
}

package app.myfinhub.android.core.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity

interface BiometricGateway {
    fun capability(context: Context): BiometricCapability
    fun authenticate(activity: FragmentActivity, callback: (BiometricResult) -> Unit)
    fun cancelAuthentication() = Unit
}

enum class BiometricCapability {
    AVAILABLE,
    NOT_ENROLLED,
    UNAVAILABLE,
}

sealed interface BiometricResult {
    data object Success : BiometricResult
    data object PinFallbackRequested : BiometricResult
    data object Cancelled : BiometricResult
    data class Error(val code: Int) : BiometricResult
}

class AndroidBiometricGateway : BiometricGateway {
    // All platform interactions/callbacks occur on the host main thread. A
    // canceled prompt remains outstanding until its terminal callback drains.
    private var pendingToken: Any? = null
    private var activePrompt: BiometricPrompt? = null

    override fun cancelAuthentication() {
        try {
            activePrompt?.cancelAuthentication()
        } catch (_: Exception) {
            // Fail closed: never re-associate a still-pending platform result.
        }
    }

    override fun capability(context: Context): BiometricCapability = when (
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    ) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricCapability.AVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricCapability.NOT_ENROLLED
        else -> BiometricCapability.UNAVAILABLE
    }

    override fun authenticate(
        activity: FragmentActivity,
        callback: (BiometricResult) -> Unit,
    ) {
        if (pendingToken != null) {
            callback(BiometricResult.Error(BiometricPrompt.ERROR_CANCELED))
            return
        }
        val token = Any()
        pendingToken = token
        fun finish(result: BiometricResult) {
            if (pendingToken !== token) return
            pendingToken = null
            activePrompt = null
            callback(result)
        }
        try {
            val prompt = BiometricPrompt(
                activity,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        finish(BiometricResult.Success)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        when (errorCode) {
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON -> finish(BiometricResult.PinFallbackRequested)
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_CANCELED -> finish(BiometricResult.Cancelled)
                            else -> finish(BiometricResult.Error(errorCode))
                        }
                    }
                },
            )
            if (pendingToken !== token) return
            activePrompt = prompt
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Ξεκλείδωμα MyFinHub")
                .setSubtitle("Επιβεβαίωσε την ταυτότητά σου για τοπική πρόσβαση")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText("Χρήση PIN")
                .build()
            prompt.authenticate(promptInfo)
        } catch (_: Exception) {
            finish(BiometricResult.Error(BiometricPrompt.ERROR_HW_UNAVAILABLE))
        }
    }
}

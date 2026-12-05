package app.myfinhub.android.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.annotation.RequiresApi
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** Transient platform prompt identity. No PIN, lease or key material is persisted here. */
class SharedBiometricPrompt internal constructor(
    internal val nonce: String,
    internal val enrollment: Boolean,
    internal val alias: String,
    internal val signature: Signature,
    internal val chain: List<String>?,
) {
    internal fun proof(authenticated: Signature?): String? {
        if (authenticated !== signature) return null
        return try {
            val mode = if (enrollment) "enroll" else "unlock"
            signature.update("myfinhub-android-biometric/v1\n$mode\n$nonce".toByteArray(Charsets.UTF_8))
            encodeBiometricBytes(signature.sign())
        } catch (_: Exception) { null }
    }

    override fun toString() = "SharedBiometricPrompt(<redacted>)"
}

private val BASE64_FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
private fun encodeBiometricBytes(bytes: ByteArray) = Base64.encodeToString(bytes, BASE64_FLAGS)

/** Key operations fail closed; API 30+ strong biometrics only (not the OS PIN). */
internal class SharedBiometricKeyStore(private val context: Context) {
    private val preferences = context.getSharedPreferences("shared_biometric_key_aliases", Context.MODE_PRIVATE)

    fun capability(): BiometricCapability {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return BiometricCapability.UNAVAILABLE
        return try {
            when (BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
                BiometricManager.BIOMETRIC_SUCCESS -> BiometricCapability.AVAILABLE
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricCapability.NOT_ENROLLED
                else -> BiometricCapability.UNAVAILABLE
            }
        } catch (_: Exception) { BiometricCapability.UNAVAILABLE }
    }

    fun capable() = capability() == BiometricCapability.AVAILABLE

    private fun ownerKey(owner: String) = encodeBiometricBytes(
        MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8)),
    )

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun hasKey(owner: String): Boolean = capable() && try {
        val alias = preferences.getString(ownerKey(owner), null)
        alias != null && store().containsAlias(alias)
    } catch (_: Exception) { false }

    fun prepareEnrollment(owner: String, nonce: String): SharedBiometricPrompt? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !capable()) return null
        val alias = "myfinhub.shared.bio.${ownerKey(owner)}.$nonce"
        return try {
            val challenge = Base64.decode(nonce, BASE64_FLAGS)
            require(challenge.size == 32)
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    .setInvalidatedByBiometricEnrollment(true)
                    .setAttestationChallenge(challenge)
                    .build(),
            )
            generator.generateKeyPair()
            val keys = store()
            val chain = requireNotNull(keys.getCertificateChain(alias)).map { encodeBiometricBytes(it.encoded) }
            require(chain.size in 2..8)
            SharedBiometricPrompt(nonce, true, alias, prepareSignature(keys, alias), chain)
        } catch (_: Exception) {
            delete(alias)
            null
        }
    }

    fun prepareUnlock(owner: String, nonce: String): SharedBiometricPrompt? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !capable()) return null
        val alias = preferences.getString(ownerKey(owner), null) ?: return null
        return try {
            SharedBiometricPrompt(nonce, false, alias, prepareSignature(store(), alias), null)
        } catch (_: Exception) {
            // Invalidated/missing keys require explicit common PIN enrollment again.
            preferences.edit().remove(ownerKey(owner)).apply()
            delete(alias)
            null
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun prepareSignature(keys: KeyStore, alias: String): Signature {
        val key = keys.getKey(alias, null) as PrivateKey
        val info = KeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
        require(info.isInsideSecureHardware && info.isUserAuthenticationRequirementEnforcedBySecureHardware &&
            info.isUserAuthenticationRequired && info.userAuthenticationType == KeyProperties.AUTH_BIOMETRIC_STRONG &&
            info.userAuthenticationValidityDurationSeconds <= 0 && info.isInvalidatedByBiometricEnrollment)
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    /** Replace the local pointer only after the server verified the new key. */
    fun acceptEnrollment(owner: String, prompt: SharedBiometricPrompt): Boolean {
        require(prompt.enrollment)
        return try {
            val key = ownerKey(owner)
            val old = preferences.getString(key, null)
            if (!preferences.edit().putString(key, prompt.alias).commit()) return false
            if (old != null && old != prompt.alias) delete(old)
            true
        } catch (_: Exception) { false }
    }

    fun discard(prompt: SharedBiometricPrompt) {
        if (prompt.enrollment) delete(prompt.alias)
    }

    private fun delete(alias: String) {
        try { store().deleteEntry(alias) } catch (_: Exception) { /* No local authorization from this key. */ }
    }
}

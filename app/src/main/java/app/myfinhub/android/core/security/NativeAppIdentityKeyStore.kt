package app.myfinhub.android.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.network.NativeLockChallenge
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The local PIN/biometric verifier gates use of this independent app-identity
 * key. It is not a biometric key or a server-verifiable PIN assertion.
 * The server verifies hardware provenance, exact signed app, boot and nonce.
 */
internal class NativeAppIdentityKeyStore(private val context: Context) {
    internal data class Proof(val signature: String, val chain: List<String>?) {
        override fun toString() = "NativeAppIdentityProof(<redacted>)"
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun alias(session: AuthSession): String {
        val payload = session.accessToken.split('.').getOrNull(1) ?: error("Missing session identity")
        val claims = Json.parseToJsonElement(Base64.decode(payload, FLAGS).decodeToString()) as? JsonObject
        val sid = (claims?.get("session_id") as? JsonPrimitive)?.takeIf { it.isString }?.content
        require(sid != null && SID.matches(sid))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${session.userId}:$sid".toByteArray(Charsets.UTF_8))
        return "myfinhub.native.identity.${encode(digest)}"
    }

    fun prepare(session: AuthSession, challenge: NativeLockChallenge): Proof? = try {
        val nonce = Base64.decode(challenge.nonce, FLAGS)
        require(nonce.size == 32 && encode(nonce) == challenge.nonce)
        val alias = alias(session)
        val ks = store()
        val chain = if (challenge.mode == "enroll") {
            // The server explicitly reports no previously verified key. An
            // interrupted enrollment may have left an unregistered local key.
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .setAttestationChallenge(nonce)
                    .build())
                generateKeyPair()
            }
            requireNotNull(store().getCertificateChain(alias)).map { encode(it.encoded) }
                .also { require(it.size in 2..8) }
        } else {
            require(challenge.mode == "unlock")
            null
        }
        // Never silently regenerate an already registered key.
        val key = store().getKey(alias, null) as? PrivateKey ?: error("Native identity key missing")
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update("myfinhub-android-native-lock/v1\n${challenge.mode}\n${challenge.nonce}".toByteArray(Charsets.UTF_8))
            encode(sign())
        }
        Proof(signature, chain)
    } catch (_: Exception) { null }

    fun clear(session: AuthSession) {
        runCatching { val ks = store(); val alias = alias(session); if (ks.containsAlias(alias)) ks.deleteEntry(alias) }
    }

    /** Upgrade-only cleanup of the retired shared-biometric aliases. The
     * independent local PIN verifier and other secure stores are untouched. */
    fun retireLegacySharedBiometricKeys() {
        runCatching {
            val ks = store()
            val aliases = ks.aliases().toList().filter { it.startsWith("myfinhub.shared.bio.") }
            aliases.forEach { ks.deleteEntry(it) }
            context.getSharedPreferences("shared_biometric_key_aliases", Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    private companion object {
        const val FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        val SID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, FLAGS)
    }
}

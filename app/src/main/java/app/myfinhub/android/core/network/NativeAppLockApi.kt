package app.myfinhub.android.core.network

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.config.AppConfiguration
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A server-issued ticket is never a serializable credential or a replacement for AAL2. */
internal class NativeAppUnlockTicket private constructor(
    private val value: String,
    private val ownerId: String,
    private val accessToken: String,
) {
    // Conservative: any bearer rotation requires fresh verification, even for the same owner.
    internal fun valueFor(session: AuthSession): String? = value.takeIf {
        session.assuranceLevel == AssuranceLevel.AAL2 && session.userId == ownerId &&
            session.accessToken == accessToken
    }
    override fun toString() = "NativeAppUnlockTicket(<redacted>)"

    companion object {
        internal fun fromVerifiedResponse(value: String, session: AuthSession): NativeAppUnlockTicket? =
            if (Regex("^[A-Za-z0-9_-]{43}$").matches(value) &&
                session.assuranceLevel == AssuranceLevel.AAL2 && session.accessToken.isNotBlank()) {
                NativeAppUnlockTicket(value, session.userId, session.accessToken)
            } else null
    }
}

internal sealed interface NativeAppLockResult<out T> {
    data class Success<T>(val value: T) : NativeAppLockResult<T>
    data class Failure(val kind: NativeAppLockFailure, val httpStatus: Int? = null) : NativeAppLockResult<Nothing>
}

internal enum class NativeAppLockFailure {
    BUILD_NOT_CONFIGURED, AUTH_REQUIRED, MFA_REQUIRED, INVALID_INPUT, WRONG_SESSION,
    FORBIDDEN, LOCK_REQUIRED, RATE_LIMITED, UNAVAILABLE, NETWORK, MALFORMED_RESPONSE,
}

/** Transport for a local-unlock-authorized app identity proof; never carries a PIN. */
internal class NativeAppLockApi(
    private val configuration: AppConfiguration,
    client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val client = client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun begin(session: AuthSession): NativeAppLockResult<NativeLockChallenge> =
        execute(session, buildJsonObject { put("action", "begin") }) { row ->
            require(row.keys == setOf("ok", "mode", "nonce") && row.strictBoolean("ok") == true)
            val mode = requireNotNull(row.strictString("mode"))
            require(mode == "enroll" || mode == "unlock")
            val nonce = requireNotNull(row.strictString("nonce"))
            require(nonce.matches(BASE64_TOKEN))
            NativeLockChallenge(mode, nonce)
        }

    suspend fun complete(
        session: AuthSession, challenge: NativeLockChallenge, signature: String, chain: List<String>?,
    ): NativeAppLockResult<NativeAppUnlockTicket> {
        if (!challenge.nonce.matches(BASE64_TOKEN) || signature.length !in 11..107 ||
            (challenge.mode == "enroll" && (chain == null || chain.size !in 2..8)) ||
            (challenge.mode == "unlock" && chain != null) ||
            challenge.mode !in setOf("enroll", "unlock")) return failure(NativeAppLockFailure.INVALID_INPUT)
        return execute(session, buildJsonObject {
            put("action", "complete"); put("nonce", challenge.nonce); put("signature", signature)
            chain?.let { certificates -> put("chain", buildJsonArray { certificates.forEach { add(JsonPrimitive(it)) } }) }
        }) { row ->
            require(row.keys == setOf("ok", "idleMinutes", "unlockToken") && row.strictBoolean("ok") == true && row.strictLong("idleMinutes") == 5L)
            requireNotNull(NativeAppUnlockTicket.fromVerifiedResponse(requireNotNull(row.strictString("unlockToken")), session))
        }
    }

    suspend fun touch(session: AuthSession, ticket: NativeAppUnlockTicket): NativeAppLockResult<Unit> =
        updateTicket(session, ticket, "touch")

    suspend fun revoke(session: AuthSession, ticket: NativeAppUnlockTicket): NativeAppLockResult<Unit> =
        updateTicket(session, ticket, "revoke")

    private suspend fun updateTicket(
        session: AuthSession, ticket: NativeAppUnlockTicket, action: String,
    ): NativeAppLockResult<Unit> {
        val token = ticket.valueFor(session) ?: return failure(NativeAppLockFailure.WRONG_SESSION)
        return execute(session, buildJsonObject { put("action", action); put("unlockToken", token) }) { row ->
            // A stale revoke is harmless (it cannot affect a replacement lease).
            require(row.keys == setOf("ok"))
            val ok = requireNotNull(row.strictBoolean("ok"))
            require(ok || action == "revoke")
        }
    }

    private suspend fun <T> execute(
        session: AuthSession, payload: JsonObject, parse: (JsonObject) -> T,
    ): NativeAppLockResult<T> = withContext(Dispatchers.IO) {
        when {
            session.accessToken.isBlank() -> return@withContext failure(NativeAppLockFailure.AUTH_REQUIRED)
            session.assuranceLevel != AssuranceLevel.AAL2 -> return@withContext failure(NativeAppLockFailure.MFA_REQUIRED)
            !configuration.isConfigured -> return@withContext failure(NativeAppLockFailure.BUILD_NOT_CONFIGURED)
        }
        try {
            val builder = Request.Builder()
                .url("${configuration.myFinHubApiBaseUrl}$NATIVE_PATH")
                .header("Authorization", "Bearer ${session.accessToken}")
                .header("Accept", "application/json")
            val request = builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
            client.newCall(request).execute().use { response ->
                if (response.code != 200) {
                    val kind = when (response.code) {
                        401 -> NativeAppLockFailure.AUTH_REQUIRED
                        403 -> NativeAppLockFailure.FORBIDDEN
                        423 -> NativeAppLockFailure.LOCK_REQUIRED
                        429 -> NativeAppLockFailure.RATE_LIMITED
                        else -> NativeAppLockFailure.UNAVAILABLE
                    }
                    return@withContext failure(kind, response.code)
                }
                val bytes = response.peekBody(MAX_RESPONSE_BYTES + 1).bytes()
                if (bytes.size.toLong() > MAX_RESPONSE_BYTES) return@withContext failure(NativeAppLockFailure.MALFORMED_RESPONSE, 200)
                try {
                    val row = json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject ?: error("Invalid object")
                    NativeAppLockResult.Success(parse(row))
                } catch (_: Exception) {
                    failure(NativeAppLockFailure.MALFORMED_RESPONSE, 200)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            failure(NativeAppLockFailure.NETWORK)
        } catch (_: Exception) {
            failure(NativeAppLockFailure.UNAVAILABLE)
        }
    }

    private fun JsonObject.strictBoolean(key: String) = (this[key] as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull
    private fun JsonObject.strictLong(key: String) = (this[key] as? JsonPrimitive)
        ?.takeUnless { it.isString }?.longOrNull
    private fun JsonObject.strictString(key: String) = (this[key] as? JsonPrimitive)
        ?.takeIf { it.isString }?.content
    private fun failure(kind: NativeAppLockFailure, status: Int? = null) = NativeAppLockResult.Failure(kind, status)

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val MAX_RESPONSE_BYTES = 8192L
        const val NATIVE_PATH = "/api/auth/app-lock-native"
        val BASE64_TOKEN = Regex("^[A-Za-z0-9_-]{43}$")
    }
}

internal data class NativeLockChallenge(val mode: String, val nonce: String) {
    override fun toString() = "NativeLockChallenge(<redacted>)"
}

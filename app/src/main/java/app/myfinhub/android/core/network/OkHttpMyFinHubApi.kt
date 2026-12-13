package app.myfinhub.android.core.network

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalFinanceEnvelope
import app.myfinhub.android.core.data.CanonicalWriteReceipt
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

private val ACCOUNT_METADATA_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,159}$")

class OkHttpMyFinHubApi internal constructor(
    private val configuration: AppConfiguration,
    client: OkHttpClient,
    private val json: Json,
    private val appLockAuthority: NativeAppLockAuthority?,
) : MyFinHubApi {
    constructor(
        configuration: AppConfiguration,
        client: OkHttpClient,
        json: Json = Json { ignoreUnknownKeys = true },
    ) : this(configuration, client, json, null)

    internal constructor(
        configuration: AppConfiguration,
        client: OkHttpClient,
        appLockAuthority: NativeAppLockAuthority,
    ) : this(configuration, client, Json { ignoreUnknownKeys = true }, appLockAuthority)

    // Unlock tickets must not follow redirects or leave the configured API origin.
    private val client = if (appLockAuthority != null) client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .retryOnConnectionFailure(false)
        .build()
    else client

    override suspend fun loadFinanceData(session: AuthSession): ApiResult<CanonicalFinanceEnvelope> {
        val gate = requestGate(session)
        if (gate != null) return gate

        val request = authenticatedRequest(session, "/api/data")
            .get()
            .build()

        return execute(request, parse = ::parseEnvelope)
    }

    override suspend fun loadAccountMetadata(
        session: AuthSession,
    ): ApiResult<Map<String, AccountMetadataRecord>> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val request = authenticatedRequest(session, "/api/account-metadata")
            .get()
            .build()
        return execute(request) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val records = payload["records"] as? JsonArray ?: error("Missing records")
                val parsed = records.mapNotNull { raw ->
                    val row = raw as? JsonObject ?: return@mapNotNull null
                    val accountId = (row["accountId"] as? JsonPrimitive)?.contentOrNull
                        ?.takeIf { ACCOUNT_METADATA_ID_REGEX.matches(it) } ?: return@mapNotNull null
                    val revision = (row["revision"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                        ?.takeIf { it > 0L } ?: return@mapNotNull null
                    val updatedAt = (row["updatedAt"] as? JsonPrimitive)?.contentOrNull
                        ?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val rawIban = (row["iban"] as? JsonPrimitive)?.contentOrNull
                    if (!isValidIban(rawIban)) return@mapNotNull null
                    AccountMetadataRecord(accountId, normalizeIban(rawIban), revision, updatedAt)
                }
                ApiResult.Success(parsed.associateBy(AccountMetadataRecord::accountId))
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun updateAccountIban(
        session: AuthSession,
        accountId: String,
        iban: String?,
        expectedRevision: Long,
    ): ApiResult<AccountMetadataRecord> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val id = accountId.trim()
        val normalized = normalizeIban(iban)
        if (!ACCOUNT_METADATA_ID_REGEX.matches(id) ||
            expectedRevision < 0L || !isValidIban(normalized)) {
            return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        }
        val body = buildJsonObject {
            put("accountId", JsonPrimitive(id))
            put("iban", normalized?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        }.toString()
        val request = authenticatedRequest(session, "/api/account-metadata")
            .header("If-Match", expectedRevision.toString())
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val row = payload["record"] as? JsonObject ?: error("Missing record")
                val returnedId = (row["accountId"] as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it == id } ?: error("Mismatched record identity")
                val revision = (row["revision"] as? JsonPrimitive)?.contentOrNull
                    ?.toLongOrNull()?.takeIf { it > expectedRevision }
                    ?: error("Missing or stale revision")
                val updatedAt = (row["updatedAt"] as? JsonPrimitive)?.contentOrNull
                    ?.takeIf(String::isNotBlank) ?: error("Missing timestamp")
                val actualIban = (row["iban"] as? JsonPrimitive)?.contentOrNull
                if (!isValidIban(actualIban) || normalizeIban(actualIban) != normalized)
                    error("Mismatched or invalid IBAN")
                ApiResult.Success(AccountMetadataRecord(
                    returnedId, normalizeIban(actualIban), revision, updatedAt,
                ))
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun loadFinancialProviders(
        session: AuthSession,
    ): ApiResult<List<FinancialProviderRecord>> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val request = authenticatedRequest(session,
            "/api/account-metadata?resource=financial-providers")
            .get()
            .build()
        return execute(request) { responseBody ->
            val providers = parseFinancialProviderCatalog(responseBody, json, configuration.supabaseUrl)
                ?: return@execute ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
            ApiResult.Success(providers)
        }
    }

    override suspend fun loadRecurringServiceAssets(
        session: AuthSession,
    ): ApiResult<List<RecurringServiceAssetRecord>> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val request = authenticatedRequest(
            session, "/api/account-metadata?resource=recurring-service-assets",
        ).get().build()
        return execute(request) { body ->
            val assets = parseRecurringServiceAssetCatalog(body, configuration.supabaseUrl)
                ?: return@execute ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
            ApiResult.Success(assets)
        }
    }

    override suspend fun changeAccountSecurity(
        session: AuthSession,
        change: WebAccountSecurityChange,
    ): ApiResult<WebAccountSecurityReceipt> {
        requestGate(session)?.let { return it }
        val normalizedEmail = (change as? WebAccountSecurityChange.Email)?.let {
            normalizedAccountSecurityEmail(it.value)
                ?: return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        }
        if (change is WebAccountSecurityChange.Password &&
            !validAccountSecurityPassword(change.current, change.replacement)) {
            return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        }
        val requestBody = buildJsonObject {
            when (change) {
                is WebAccountSecurityChange.Email -> {
                    put("action", JsonPrimitive("email"))
                    put("email", JsonPrimitive(normalizedEmail!!))
                }
                is WebAccountSecurityChange.Password -> {
                    put("action", JsonPrimitive("password"))
                    put("currentPassword", JsonPrimitive(change.current))
                    put("newPassword", JsonPrimitive(change.replacement))
                }
            }
        }.toString()
        val request = authenticatedRequest(session, "/api/auth/account")
            .patch(requestBody.toRequestBody(JSON_MEDIA_TYPE)).build()
        return execute(request) { responseBody ->
            runCatching {
                val row = json.parseToJsonElement(responseBody).jsonObject
                require((row["ok"] as? JsonPrimitive)?.booleanOrNull == true)
                val pending = (row["pendingEmail"] as? JsonPrimitive)?.contentOrNull
                val actual = (row["email"] as? JsonPrimitive)?.contentOrNull
                if (normalizedEmail != null) {
                    require(pending == normalizedEmail || actual == normalizedEmail)
                }
                ApiResult.Success(WebAccountSecurityReceipt(
                    emailPendingConfirmation = normalizedEmail != null && pending == normalizedEmail,
                ))
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun loadServerFinanceHistory(
        session: AuthSession,
    ): ApiResult<ServerFinanceHistorySummary> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val request = authenticatedRequest(session, "/api/history").get().build()
        return execute(request) { body ->
            parseServerFinanceHistory(body, json)?.let { ApiResult.Success(it) }
                ?: ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
        }
    }

    override suspend fun loadDeviceSessions(
        session: AuthSession,
    ): ApiResult<List<DeviceSessionRecord>> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val request = authenticatedRequest(session, "/api/auth/devices").get().build()
        return execute(request) { body ->
            val sessions = parseDeviceSessions(body, json)
                ?: return@execute ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
            ApiResult.Success(sessions)
        }
    }

    override suspend fun revokeOtherDeviceSession(
        session: AuthSession,
        targetSessionId: String,
    ): ApiResult<List<DeviceSessionRecord>> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val id = targetSessionId.trim()
        if (!DEVICE_SESSION_ID_REGEX.matches(id)) return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        val body = buildJsonObject {
            put("action", JsonPrimitive("revoke"))
            put("sessionId", JsonPrimitive(id))
        }.toString()
        val request = authenticatedRequest(session, "/api/auth/devices")
            .post(body.toRequestBody(JSON_MEDIA_TYPE)).build()
        return execute(request) { responseBody ->
            parseDeviceSessions(responseBody, json)?.let { ApiResult.Success(it) }
                ?: ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
        }
    }

    override suspend fun renameDeviceSession(
        session: AuthSession, targetSessionId: String, nickname: String,
    ): ApiResult<List<DeviceSessionRecord>> {
        requestGate(session)?.let { return it }
        val id = targetSessionId.trim()
        val name = normalizedDeviceNickname(nickname)
            ?: return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        if (!DEVICE_SESSION_ID_REGEX.matches(id)) return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        val body = buildJsonObject {
            put("action", JsonPrimitive("rename"))
            put("sessionId", JsonPrimitive(id))
            put("nickname", JsonPrimitive(name))
        }.toString()
        val request = authenticatedRequest(session, "/api/auth/devices")
            .post(body.toRequestBody(JSON_MEDIA_TYPE)).build()
        return execute(request) { responseBody ->
            val rows = parseDeviceSessions(responseBody, json)
                ?: return@execute ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
            val target = rows.singleOrNull { it.sessionId.equals(id, ignoreCase = true) }
            // An older server or ambiguous response must not report a confirmed rename.
            if (target == null || target.defaultLabel == null || target.nickname != name.takeIf(String::isNotBlank)) {
                ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
            } else ApiResult.Success(rows)
        }
    }

    override suspend fun saveMutableState(
        session: AuthSession,
        document: CanonicalFinanceDocument,
        expectedRevision: String,
    ): ApiResult<CanonicalWriteReceipt> {
        val gate = requestGate(session)
        if (gate != null) return gate
        if (!expectedRevision.matches(REVISION_REGEX)) {
            return ApiResult.Failure(ApiFailureKind.PRECONDITION_REQUIRED)
        }

        // The production write contract protects both the finance revision and the durable
        // undo/redo cursor. Resolve the matching history generation immediately before the PUT.
        // If another session changes either value between this GET and the PUT, the server's two
        // preconditions still fail closed with 409 instead of accepting a stale write.
        val writeGrant = appLockAuthority?.requestGrant(session)
        if (appLockAuthority != null && writeGrant == null) return appLockRequired()
        val historyGeneration = when (val history = loadHistoryGeneration(session, expectedRevision, writeGrant)) {
            is ApiResult.Success -> history.value
            is ApiResult.Failure -> return history
        }

        // Encode the entire mutable state on a worker; keep the exact history
        // precondition and captured native unlock grant for the ensuing PUT.
        val body = withContext(Dispatchers.Default) {
            buildJsonObject {
                put("state", document.state)
                put("updatedAt", JsonPrimitive(document.updatedAt))
            }.toString().toRequestBody(JSON_MEDIA_TYPE)
        }
        val request = authenticatedRequest(session, "/api/data", writeGrant)
            .header("If-Match", expectedRevision)
            .header(HISTORY_GENERATION_HEADER, historyGeneration)
            .put(body)
            .build()

        return execute(request) { responseBody ->
            runCatching {
                val receipt = json.parseToJsonElement(responseBody).jsonObject
                ApiResult.Success(
                    CanonicalWriteReceipt(
                        revision = receipt["revision"]?.jsonPrimitive?.contentOrNull ?: error("Missing revision"),
                        lastSavedAt = receipt["lastSavedAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ),
                )
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun loadCardSecrets(
        session: AuthSession,
        cardId: String,
    ): ApiResult<CardSecrets> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val normalizedCardId = cardId.trim()
        if (!CARD_ID_REGEX.matches(normalizedCardId)) return ApiResult.Failure(ApiFailureKind.INVALID_DATA)

        val body = buildJsonObject { put("cardId", JsonPrimitive(normalizedCardId)) }.toString()
        val request = authenticatedRequest(session, "/api/card-secrets")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request, notFoundKind = ApiFailureKind.INVALID_DATA) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val pan = payload.nullableString("pan")
                val expiry = payload.nullableString("expiry")
                val cvv = payload.nullableString("cvv")
                if (pan == null && expiry == null && cvv == null) error("Empty card secret")
                ApiResult.Success(CardSecrets(pan = pan, expiry = expiry, cvv = cvv))
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun saveCardSecrets(
        session: AuthSession,
        cardId: String,
        update: CardSecretUpdate,
    ): ApiResult<CardSecretWriteReceipt> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val normalizedCardId = cardId.trim()
        if (!CARD_ID_REGEX.matches(normalizedCardId)) return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        // The ViewModel validates ordinary entry, but direct callers and
        // future migrations must not bypass the Web v1.7 write contract.
        // Reject invalid writes before constructing any HTTP request.
        if (!CardSecretNewWriteContract.isValidNewWrite(update)) {
            return ApiResult.Failure(ApiFailureKind.INVALID_DATA)
        }

        val body = buildJsonObject {
            put("cardId", JsonPrimitive(normalizedCardId))
            update.pan?.let { put("pan", JsonPrimitive(it)) }
            update.expiry?.let { put("expiry", JsonPrimitive(it)) }
            update.cvv?.let { put("cvv", JsonPrimitive(it)) }
        }.toString()
        val request = authenticatedRequest(session, "/api/card-secrets")
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val saved = payload["saved"]?.jsonPrimitive?.booleanOrNull ?: error("Missing saved flag")
                if (!saved) error("Card secret was not saved")
                ApiResult.Success(
                    CardSecretWriteReceipt(
                        saved = true,
                        last4 = payload.nullableString("last4"),
                    ),
                )
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    override suspend fun deleteCardSecrets(
        session: AuthSession,
        cardId: String,
    ): ApiResult<CardSecretDeleteReceipt> =
        deleteCardSecretsRequest(session, cardId, requireCommittedDeletion = false)

    override suspend fun deleteCommittedCardSecrets(
        session: AuthSession,
        cardId: String,
    ): ApiResult<CardSecretDeleteReceipt> =
        deleteCardSecretsRequest(session, cardId, requireCommittedDeletion = true)

    private suspend fun deleteCardSecretsRequest(
        session: AuthSession,
        cardId: String,
        requireCommittedDeletion: Boolean,
    ): ApiResult<CardSecretDeleteReceipt> {
        val gate = requestGate(session)
        if (gate != null) return gate
        val normalizedCardId = cardId.trim()
        if (!CARD_ID_REGEX.matches(normalizedCardId)) return ApiResult.Failure(ApiFailureKind.INVALID_DATA)

        val body = buildJsonObject {
            put("cardId", JsonPrimitive(normalizedCardId))
            if (requireCommittedDeletion) put("requireCommittedDeletion", JsonPrimitive(true))
        }.toString()
        val request = authenticatedRequest(session, "/api/card-secrets")
            .delete(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val deleted = payload["deleted"]?.jsonPrimitive?.booleanOrNull ?: error("Missing deleted flag")
                if (!deleted) error("Card secret was not deleted")
                ApiResult.Success(CardSecretDeleteReceipt(deleted = true))
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    private suspend fun loadHistoryGeneration(
        session: AuthSession,
        expectedRevision: String,
        grant: NativeAppLockAuthority.Grant?,
    ): ApiResult<String> {
        val request = authenticatedRequest(session, "/api/history", grant)
            .get()
            .build()
        return execute(request) { responseBody ->
            runCatching {
                val payload = json.parseToJsonElement(responseBody).jsonObject
                val available = payload["available"]?.jsonPrimitive?.booleanOrNull
                    ?: error("Missing history availability")
                val generation = payload["generation"]?.jsonPrimitive?.contentOrNull
                    ?: error("Missing history generation")
                val financeRevision = payload["financeRevision"]?.jsonPrimitive?.contentOrNull
                    ?: error("Missing history finance revision")
                when {
                    !available -> ApiResult.Failure(ApiFailureKind.PRECONDITION_REQUIRED)
                    !generation.matches(REVISION_REGEX) || !financeRevision.matches(REVISION_REGEX) ->
                        ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE)
                    financeRevision != expectedRevision -> ApiResult.Failure(ApiFailureKind.REVISION_CONFLICT)
                    else -> ApiResult.Success(generation)
                }
            }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }
        }
    }

    private fun requestGate(session: AuthSession): ApiResult.Failure? = when {
        session.accessToken.isBlank() -> ApiResult.Failure(ApiFailureKind.AUTH_REQUIRED)
        session.assuranceLevel != AssuranceLevel.AAL2 -> ApiResult.Failure(ApiFailureKind.MFA_REQUIRED)
        !configuration.isConfigured -> ApiResult.Failure(ApiFailureKind.BUILD_NOT_CONFIGURED)
        appLockAuthority != null && appLockAuthority.requestGrant(session) == null -> appLockRequired()
        else -> null
    }

    private fun authenticatedRequest(
        session: AuthSession,
        path: String,
        grant: NativeAppLockAuthority.Grant? = appLockAuthority?.requestGrant(session),
    ): Request.Builder = Request.Builder()
        .url("${configuration.myFinHubApiBaseUrl}$path")
        .header("Authorization", "Bearer ${session.accessToken}")
        .header("Accept", "application/json")
        .apply {
            grant?.let { tag(NativeAppLockAuthority.Grant::class.java, it) }
        }

    private fun appLockRequired(status: Int? = null, code: String = "APP_LOCK_REQUIRED") =
        ApiResult.Failure(ApiFailureKind.APP_LOCK_REQUIRED, statusCode = status, serverCode = code)

    private fun parseEnvelope(body: String): ApiResult<CanonicalFinanceEnvelope> = runCatching {
        val envelope = json.parseToJsonElement(body).jsonObject
        val data = envelope["data"]?.jsonObject ?: error("Missing data")
        val revision = envelope["revision"]?.jsonPrimitive?.contentOrNull ?: error("Missing revision")
        val lastSavedAt = envelope["lastSavedAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
        ApiResult.Success(
            CanonicalFinanceEnvelope(
                document = CanonicalFinanceDocument(data),
                revision = revision,
                lastSavedAt = lastSavedAt,
            ),
        )
    }.getOrElse { ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE) }

    private fun JsonObject.nullableString(name: String): String? =
        this[name]?.jsonPrimitive?.contentOrNull

    private suspend fun <T> execute(
        request: Request,
        notFoundKind: ApiFailureKind? = null,
        parse: (String) -> ApiResult<T>,
    ): ApiResult<T> {
        val grant = request.tag(NativeAppLockAuthority.Grant::class.java)
        val result: ApiResult<T> = withContext(Dispatchers.IO) {
            try {
                val outbound = if (appLockAuthority != null) {
                    if (grant == null || !appLockAuthority.isCurrent(grant)) return@withContext appLockRequired()
                    request.newBuilder().apply {
                        grant.headerValue()?.let { header("X-MyFinHub-Android-Unlock", it) }
                    }.build()
                } else request
                val call = client.newCall(outbound)
                val readOnly = request.method == "GET"
                val consume: (Response) -> ApiResult<T> = consume@{ response ->
                    val status = response.code
                    val body = response.body.string()
                    if (readOnly) coroutineContext.ensureActive()
                    if (appLockAuthority != null && (grant == null || !appLockAuthority.isCurrent(grant))) {
                        return@consume appLockRequired()
                    }
                    val lockCode = if (status == 423 || status == 503) safeFinanceErrorMetadata(body).first else null
                    if (status == 423 || (status == 503 && lockCode in setOf("APP_LOCK_UNAVAILABLE", "APP_LOCK_NOT_MIGRATED", "APP_LOCK_INVALID_RESPONSE"))) {
                        if (grant != null) appLockAuthority?.reject(grant)
                        return@consume appLockRequired(status, lockCode ?: "APP_LOCK_REQUIRED")
                    }
                    when {
                        response.isSuccessful -> safeParse(status, body, parse)
                        status == 401 -> ApiResult.Failure(ApiFailureKind.AUTH_REQUIRED, statusCode = status)
                        status == 403 -> {
                            // 403 is also used for owner/permission denial: do not misreport it as MFA.
                            // Only an explicit, allowlisted MFA_REQUIRED code may request re-verification.
                            val (serverCode, requestId) = safeFinanceErrorMetadata(body)
                            ApiResult.Failure(
                                kind = if (serverCode == "MFA_REQUIRED") ApiFailureKind.MFA_REQUIRED
                                    else ApiFailureKind.FORBIDDEN,
                                statusCode = status,
                                serverCode = serverCode,
                                requestId = requestId,
                            )
                        }
                        status == 404 && notFoundKind != null -> {
                            // Only an explicit canonical vault-absence code may
                            // authorize legacy migration; status alone is insufficient.
                            val (serverCode, requestId) = safeFinanceErrorMetadata(body)
                            ApiResult.Failure(
                                notFoundKind,
                                statusCode = status,
                                serverCode = serverCode,
                                requestId = requestId,
                            )
                        }
                        status == 409 -> {
                            // The Web finance server rejects saves while card-secret cleanup is
                            // pending. That is not a revision mismatch; never offer a stale retry.
                            val (serverCode, requestId) = safeFinanceErrorMetadata(body)
                            ApiResult.Failure(
                                kind = if (serverCode == "CARD_CLEANUP_INTENT_REQUIRED")
                                    ApiFailureKind.CARD_CLEANUP_REQUIRED else ApiFailureKind.REVISION_CONFLICT,
                                statusCode = status,
                                serverCode = serverCode,
                                requestId = requestId,
                            )
                        }
                        status == 428 -> ApiResult.Failure(ApiFailureKind.PRECONDITION_REQUIRED, statusCode = status)
                        status == 400 || status == 422 -> {
                            val (serverCode, requestId) = safeFinanceErrorMetadata(body)
                            // The Web device-session last_seen_at monotonicity guard can
                            // reject a concurrent metadata touch as HTTP 400 before
                            // finance data is read. Only this exact allowlisted code
                            // is a transient server failure; actual finance validation
                            // errors remain non-retryable and fail closed.
                            val deviceSessionTouchFailed =
                                status == 400 && serverCode == "DEVICE_REGISTRY_UNAVAILABLE"
                            ApiResult.Failure(
                                kind = if (deviceSessionTouchFailed) ApiFailureKind.SERVER
                                    else ApiFailureKind.INVALID_DATA,
                                retryable = deviceSessionTouchFailed,
                                statusCode = status,
                                serverCode = serverCode,
                                requestId = requestId,
                            )
                        }
                        status == 429 -> ApiResult.Failure(ApiFailureKind.RATE_LIMITED, retryable = true, statusCode = status)
                        status in 500..599 -> ApiResult.Failure(ApiFailureKind.SERVER, retryable = true, statusCode = status)
                        else -> ApiResult.Failure(ApiFailureKind.SERVER, statusCode = status)
                    }
                }
                // Cancel only read transport (including write-preflight GET).
                // A dispatched money write must keep its existing one-attempt,
                // ambiguous-receipt recovery semantics.
                if (readOnly) executeCancellableRead(call, consume)
                else call.execute().use { consume(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                ApiResult.Failure(ApiFailureKind.NETWORK, retryable = true)
            } catch (_: Exception) {
                ApiResult.Failure(ApiFailureKind.SERVER, retryable = true)
            }
        }
        // Re-check on the caller dispatcher after the potentially blocking IO handoff.
        // Preserve the precise lock-required error, but never publish old successes or
        // unrelated failures into a newly unlocked generation.
        if (result is ApiResult.Failure && result.kind == ApiFailureKind.APP_LOCK_REQUIRED) return result
        if (appLockAuthority != null && (grant == null || !appLockAuthority.isCurrent(grant))) return appLockRequired()
        return result
    }

    /**
     * Called on IO. Keep the synchronous OkHttp path and register cancellation
     * before executing, through response consumption and parsing. Cancellation
     * can close an in-flight socket instead of waiting for the call timeout.
     */
    private suspend fun <T> executeCancellableRead(
        call: Call,
        consume: (Response) -> ApiResult<T>,
    ): ApiResult<T> = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        val result = try {
            call.execute().use { consume(it) }
        } catch (failure: Exception) {
            continuation.resumeWithException(failure)
            return@suspendCancellableCoroutine
        }
        continuation.resume(result)
    }

    /** Bounded response metadata only; never display the raw server error or finance payload. */
    private fun safeFinanceErrorMetadata(body: String): Pair<String?, String?> {
        if (body.length > 2_048) return null to null
        val payload = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return null to null
        val code = (payload["code"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf { it in SAFE_FINANCE_ERROR_CODES }
        val requestId = (payload["requestId"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf { SAFE_REQUEST_ID_REGEX.matches(it) }
        return code to requestId
    }

    private fun <T> safeParse(
        status: Int,
        body: String,
        parse: (String) -> ApiResult<T>,
    ): ApiResult<T> = try {
        when (val parsed = parse(body)) {
            is ApiResult.Success -> parsed
            is ApiResult.Failure -> if (parsed.statusCode == null) parsed.copy(statusCode = status) else parsed
        }
    } catch (_: Exception) {
        ApiResult.Failure(ApiFailureKind.MALFORMED_RESPONSE, statusCode = status)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val REVISION_REGEX = Regex("^(0|[1-9]\\d*)$")
        val CARD_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,159}$")
        val DEVICE_SESSION_ID_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
            RegexOption.IGNORE_CASE,
        )
        const val HISTORY_GENERATION_HEADER = "x-rheomiq-history-generation"
        val SAFE_FINANCE_ERROR_CODES = setOf(
            "INVALID_DATA", "INVALID_SCHEMA_VERSION", "INVALID_REVISION",
            "MFA_REQUIRED", "FORBIDDEN", "REVISION_CONFLICT",
            "HISTORY_CURSOR_CONFLICT", "CARD_CLEANUP_INTENT_REQUIRED", "CARD_SECRET_NOT_FOUND",
            "DEVICE_REGISTRY_UNAVAILABLE", "APP_LOCK_REQUIRED", "APP_LOCK_UNAVAILABLE",
            "APP_LOCK_NOT_MIGRATED", "APP_LOCK_INVALID_RESPONSE",
        )
        val SAFE_REQUEST_ID_REGEX = Regex("^[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}$")
    }
}

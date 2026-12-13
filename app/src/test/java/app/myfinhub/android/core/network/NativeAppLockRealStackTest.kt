package app.myfinhub.android.core.network

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthResult
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.auth.SupabaseAuthGateway
import app.myfinhub.android.core.config.AppConfiguration
import app.myfinhub.android.core.data.withMutableState
import java.io.File
import java.io.EOFException
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.Proxy
import java.nio.ByteBuffer
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in proof against the pinned, disposable Web + real local GoTrue/PostgREST stack.
 * No live URL, admin key, production credential, cookie fallback or mock server is accepted.
 * The runner creates synthetic users and a canonical synthetic finance fixture.
 */
class NativeAppLockRealStackTest {
    private val web = "http://127.0.0.1:4317"
    private val supabase = "http://127.0.0.1:54321"
    private val jsonType = "application/json".toMediaType()
    private lateinit var key: String
    private lateinit var client: OkHttpClient
    private lateinit var rawFixtureClient: OkHttpClient
    private lateinit var gateway: SupabaseAuthGateway
    private lateinit var lock: NativeAppLockApi

    @Test
    fun nativeIndependentLockAgainstRealLocalStack() {
        assumeTrue("Opt-in isolated stack only", System.getenv("MYFINHUB_RUN_ISOLATED_LOCK_TEST") == "1")
        check(System.getenv("RUNNER_ENVIRONMENT") == "github-hosted" && System.getenv("GITHUB_ACTIONS") == "true")
        runBlocking {
            key = input("MYFINHUB_ISOLATED_PUBLISHABLE_KEY")
            val ownerEmail = input("MYFINHUB_ISOLATED_OWNER_EMAIL")
            val outsiderEmail = input("MYFINHUB_ISOLATED_OUTSIDER_EMAIL")
            val password = input("MYFINHUB_ISOLATED_PASSWORD")
            check(ownerEmail.endsWith("@example.test") && outsiderEmail.endsWith("@example.test"))
            val fixture = File(input("MYFINHUB_ISOLATED_FIXTURE")).readText()
            val transportListener = object : EventListener() {
                override fun callFailed(call: Call, ioe: IOException) {
                    // Fixed categories only. Never print request, URL, exception message or headers.
                    val causes = generateSequence<Throwable>(ioe) { it.cause }.take(8).toList()
                    val kind = when {
                        causes.any { it is SocketTimeoutException } -> "TIMEOUT"
                        causes.any { it is EOFException } -> "EOF"
                        causes.any { it is ProtocolException } -> "PROTOCOL"
                        causes.any { it is SocketException } -> "SOCKET"
                        else -> "OTHER_IO"
                    }
                    println("ISOLATED_HTTP_TRANSPORT=$kind")
                }
            }
            client = NetworkClientFactory.create().newBuilder()
                .proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false)
                .eventListener(transportListener).build()
            // Raw HTTP setup/negative probes are test harness traffic, not the
            // native API. Keep them on fresh loopback connections: the TOTP
            // wait can outlive the local Node server's idle keep-alive window.
            // Never resend an ambiguous POST. The actual native auth/finance
            // clients retain the real production connection and retry policy.
            rawFixtureClient = client.newBuilder()
                .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                .build()
            val configuration = AppConfiguration(web, supabase, key)
            gateway = SupabaseAuthGateway(configuration, client)
            lock = NativeAppLockApi(configuration, client)
            // Deliberately freeze the *test* client clock so the actual database expiry
            // and 423 response, not only local expiry, are proven below.
            val authority = NativeAppLockAuthority(nowMillis = { 0L })
            val finance = OkHttpMyFinHubApi(configuration, client, authority)

            expectHttp("no credentials", raw(web, "/api/auth/app-lock-native", method = "POST", body = """{"action":"begin"}"""), 401)
            val aal1 = authSuccess("owner password", gateway.signInWithPassword(ownerEmail, password.toCharArray()))
            assertEquals(AssuranceLevel.AAL1, aal1.assuranceLevel)
            assertTrue("Native AAL1 status must fail", lock.begin(aal1) is NativeAppLockResult.Failure)
            expectHttp("server AAL1", raw(web, "/api/auth/app-lock-native", aal1.accessToken, "POST", """{"action":"begin"}"""), 403)
            val credentialProbe = """{"action":"email","email":"rejected@example.test"}"""
            expectHttp("AAL1 device list", raw(web, "/api/auth/devices", aal1.accessToken), 403)
            expectHttp("AAL1 account mutation", raw(web, "/api/auth/account", aal1.accessToken, "PATCH", credentialProbe), 403)
            val (owner, totpSecret, enrollmentCode) = enroll(aal1)
            assertEquals(AssuranceLevel.AAL2, owner.assuranceLevel)
            val outsiderAal1 = authSuccess("outsider password", gateway.signInWithPassword(outsiderEmail, password.toCharArray()))
            val outsider = enroll(outsiderAal1).first
            assertEquals(AssuranceLevel.AAL2, outsider.assuranceLevel)
            assertTrue("Nonowner AAL2 must fail", lock.begin(outsider) is NativeAppLockResult.Failure)

            assertFalse("No native grant before local proof", authority.canPresent(owner))
            expectGate("local presentation gate", finance.loadFinanceData(owner), false)
            var verified = verify(owner, "first", "enroll")
            assertTrue(authority.publishVerified(owner, verified, 0))
            expectHttp("import synthetic fixture", raw(web, "/api/import", owner.accessToken, "POST", fixture,
                mapOf("x-rheomiq-confirm-import" to "replace", "X-MyFinHub-Android-Unlock" to requireNotNull(verified.valueFor(owner)))), 200)
            val initial = apiSuccess("native finance", finance.loadFinanceData(owner))
            assertTrue("Synthetic state must have accounts", initial.document.accounts().isNotEmpty())
            assertTrue("Direct JWT with native lease", directRows(owner).size == 1)
            assertTrue("Nonowner direct JWT denial", directRows(outsider).isEmpty())
            val ownerId = sessionId(owner)
            expectHttp("nonowner device list", raw(web, "/api/auth/devices", outsider.accessToken), 401)
            expectHttp("nonowner account mutation", raw(web, "/api/auth/account", outsider.accessToken, "PATCH", credentialProbe), 401)

            // A second real password + TOTP login for the SAME disposable owner.
            // No admin API, forged JWT or direct insertion of a device registry row.
            val secondAal1 = authSuccess("other device password", gateway.signInWithPassword(ownerEmail, password.toCharArray()))
            val factor = authSuccess("other device factors", gateway.listFactors(secondAal1.accessToken))
                .single { it.isVerifiedTotp }
            val secondChallenge = authSuccess("other device challenge", gateway.challengeTotp(secondAal1.accessToken, factor.id))
            val secondCode = nextCode(totpSecret, enrollmentCode)
            val second = authSuccess("other device AAL2",
                gateway.verifyTotp(secondAal1.accessToken, factor.id, secondChallenge.id, secondCode.toCharArray()))
            assertEquals(AssuranceLevel.AAL2, second.assuranceLevel)
            val secondId = sessionId(second)
            assertTrue("Independent owner sessions", ownerId != secondId)
            val secondAuthority = NativeAppLockAuthority(nowMillis = { 0L })
            val secondFinance = OkHttpMyFinHubApi(configuration, client, secondAuthority)
            // The second session represents the independent Web PIN contract
            // until it enrolls its own synthetic Android application identity.
            expectHttp("configure fixture Web PIN", raw(web, "/api/auth/app-lock", second.accessToken, "POST",
                """{"action":"configure","newPin":"1234","idleMinutes":1}"""), 200)
            apiSuccess("Android independent of Web PIN", finance.loadFinanceData(owner))
            assertTrue("Other device direct JWT denied", directRows(second).isEmpty())
            expectHttp("missing native ticket", raw(web, "/api/data", owner.accessToken), 423)
            expectHttp("forged native ticket", raw(web, "/api/data", owner.accessToken,
                headers = mapOf("X-MyFinHub-Android-Unlock" to "A".repeat(43))), 423)
            expectHttp("wrong protocol ticket", raw(web, "/api/data", owner.accessToken,
                headers = mapOf("X-MyFinHub-App-Unlock" to requireNotNull(verified.valueFor(owner)))), 423)
            expectHttp("locked device list", raw(web, "/api/auth/devices", second.accessToken), 423)
            expectHttp("locked account mutation", raw(web, "/api/auth/account", second.accessToken, "PATCH", credentialProbe), 423)
            expectHttp("change fixture Web PIN", raw(web, "/api/auth/app-lock", second.accessToken, "POST",
                """{"action":"change","pin":"1234","newPin":"5678"}"""), 200)
            apiSuccess("Changing Web PIN does not revoke Android", finance.loadFinanceData(owner))
            val firstDeviceList = apiSuccess("native owner device list", finance.loadDeviceSessions(owner))
            assertTrue("List contains current and independent owner devices", firstDeviceList.any { it.sessionId == ownerId && it.current } &&
                firstDeviceList.any { it.sessionId == secondId && !it.current })
            apiSuccess("unlocked finance", finance.loadFinanceData(owner))
            apiSuccess("unlocked history", finance.loadServerFinanceHistory(owner))
            apiSuccess("unlocked account metadata", finance.loadAccountMetadata(owner))
            val renamed = apiSuccess("native rename other device", finance.renameDeviceSession(owner, secondId, "Isolated QA device"))
            assertTrue("Server returned nickname", renamed.single { it.sessionId == secondId }.nickname == "Isolated QA device")
            val renamedReadback = apiSuccess("native nickname readback", finance.loadDeviceSessions(owner))
            assertTrue("Nickname persisted", renamedReadback.single { it.sessionId == secondId }.nickname == "Isolated QA device")
            val cleared = apiSuccess("native clear device nickname", finance.renameDeviceSession(owner, secondId, ""))
            val clearedRow = cleared.single { it.sessionId == secondId }
            assertTrue("Default device label restored", clearedRow.nickname == null && clearedRow.label == clearedRow.defaultLabel)
            assertTrue("Direct JWT unlocked baseline", directRows(owner).size == 1)
            // Mutate only synthetic account display metadata in the disposable
            // canonical fixture through Android's real history/finance preconditions.
            val settings = initial.document.state["settings"]!!.jsonObject
            val names = settings["accountNames"]!!.jsonObject
            val label = "Isolated Android QA"
            val updatedNames = JsonObject(names + ("qa-cash" to JsonPrimitive(label)))
            val updatedSettings = JsonObject(settings + ("accountNames" to updatedNames))
            val updated = initial.document.withMutableState(
                JsonObject(initial.document.state + ("settings" to updatedSettings)), Instant.now().toString(),
            )
            val receipt = apiSuccess("unlocked synthetic write", finance.saveMutableState(owner, updated, initial.revision))
            assertTrue("Write advanced the revision", receipt.revision != initial.revision)
            val readback = apiSuccess("synthetic write readback", finance.loadFinanceData(owner))
            val readbackNames = readback.document.state["settings"]!!.jsonObject["accountNames"]!!.jsonObject
            assertTrue("Synthetic account label persisted", readbackNames["qa-cash"]!!.jsonPrimitive.content == label)
            if (System.getenv("MYFINHUB_RUN_ISOLATED_FINANCE_PARITY") == "1") {
                // Reuse the production client's connection/timeout/retry policy.
                // Observe existing synthetic parity traffic only; do not make extra writes.
                val measuredClient = client.newBuilder()
                    .eventListenerFactory { call -> isolatedFinanceHttpListener(call, transportListener) }
                    .build()
                val measuredFinance = OkHttpMyFinHubApi(configuration, measuredClient, authority)
                runDisposableFinanceParity(measuredFinance, owner, readback)
                println("ISOLATED_FINANCE_PARITY=PASS")
                val largeClient = client.newBuilder()
                    .eventListenerFactory { call -> isolatedFinanceHttpListener(call, transportListener, large = true) }
                    .build()
                val largeFinance = OkHttpMyFinHubApi(configuration, largeClient, authority)
                runDisposableLargeFinanceTransport(finance, largeFinance, owner)
                println("ISOLATED_FINANCE_LARGE=PASS")
            }
            lockSuccess("real touch", lock.touch(owner, verified))
            lockSuccess("real lock", lock.revoke(owner, verified))
            expectGate("server-revoked ticket", finance.loadFinanceData(owner), true)
            assertFalse(authority.canPresent(owner))
            assertTrue("Direct JWT locked again", directRows(owner).isEmpty())

            verified = verify(owner, "first", "unlock")
            assertTrue(authority.publishVerified(owner, verified, 0))
            // Advance only this disposable row, proving actual server expiry
            // without a five-minute sleep or changing the production TTL.
            expireFixture(ownerId)
            val expiredTouch = lock.touch(owner, verified)
            assertTrue("Server expired ticket rejects touch", expiredTouch is NativeAppLockResult.Failure &&
                expiredTouch.kind == NativeAppLockFailure.LOCK_REQUIRED)
            expectGate("actual server expiration", finance.loadFinanceData(owner), true)
            assertTrue("Direct JWT denied after expiration", directRows(owner).isEmpty())
            verified = verify(owner, "first", "unlock")
            assertTrue(authority.publishVerified(owner, verified, 0))
            apiSuccess("independent local proof unlocks original session", finance.loadFinanceData(owner))

            // Actually revoke the independent owner session via the native Web
            // endpoint; confirm both the API and direct RLS boundary fail closed.
            val secondVerified = verify(second, "second", "enroll")
            assertTrue(secondAuthority.publishVerified(second, secondVerified, 0))
            apiSuccess("other device unlocked finance", secondFinance.loadFinanceData(second))
            assertTrue("Other device direct JWT unlocked", directRows(second).size == 1)
            val remaining = apiSuccess("native revoke other device", finance.revokeOtherDeviceSession(owner, secondId))
            assertTrue("Revoked device removed, current retained", remaining.none { it.sessionId == secondId } &&
                remaining.any { it.sessionId == ownerId && it.current })
            val revoked = secondFinance.loadFinanceData(second)
            assertTrue("Revoked device must not load finance", revoked is ApiResult.Failure &&
                revoked.kind == ApiFailureKind.AUTH_REQUIRED)
            assertTrue("Revoked device status rejected", lock.begin(second) is NativeAppLockResult.Failure)
            assertTrue("Revoked device direct JWT denied", directRows(second).isEmpty())
            expectHttp("revoked device account route", raw(web, "/api/auth/account", second.accessToken, "PATCH", credentialProbe), 401)
            expectHttp("revoked device list route", raw(web, "/api/auth/devices", second.accessToken), 401)
            apiSuccess("current device still authorized", finance.loadDeviceSessions(owner))

            // Account updates are confined to the runner-created @example.test identity.
            // Refresh the actual unlock ticket first, not the test's frozen clock.
            lockSuccess("account stage touch", lock.touch(owner, verified))
            val replacement = "Isolated-NewPass-9!"
            val wrongPassword = finance.changeAccountSecurity(owner,
                WebAccountSecurityChange.Password("InvalidSyntheticPassword", replacement))
            assertTrue("Invalid current password rejected with HTTP 400",
                wrongPassword is ApiResult.Failure && wrongPassword.statusCode == 400)
            apiSuccess("native password change", finance.changeAccountSecurity(owner,
                WebAccountSecurityChange.Password(password, replacement)))
            assertEquals(AssuranceLevel.AAL1, authSuccess("new password accepted",
                gateway.signInWithPassword(ownerEmail, replacement.toCharArray())).assuranceLevel)
            val differentEmail = ownerEmail.replace("@", "-changed@")
            check(differentEmail.endsWith("@example.test"))
            apiSuccess("native email change", finance.changeAccountSecurity(owner, WebAccountSecurityChange.Email(differentEmail)))
        }
    }

    private fun sessionId(session: AuthSession): String {
        val sid = Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(session.accessToken.split('.')[1])))
            .jsonObject["session_id"]?.jsonPrimitive?.content ?: error("Missing session identity")
        check(Regex("^[0-9a-fA-F-]{36}$").matches(sid))
        return sid
    }

    private fun input(name: String): String = requireNotNull(System.getenv(name)?.takeIf { it.isNotBlank() }) {
        "Missing isolated fixture input: $name"
    }

    private data class Reply(val status: Int, val body: JsonElement?)
    private fun raw(base: String, path: String, bearer: String? = null, method: String = "GET",
        body: String? = null, headers: Map<String, String> = emptyMap()): Reply {
        require(base == web || base == supabase)
        require(path.startsWith("/") && !path.startsWith("//"))
        val builder = Request.Builder().url(base + path).header("Accept", "application/json")
        if (base == supabase) builder.header("apikey", key)
        bearer?.let { builder.header("Authorization", "Bearer $it") }
        headers.forEach { (name, value) -> builder.header(name, value) }
        builder.method(method, body?.toRequestBody(jsonType))
        return rawFixtureClient.newCall(builder.build()).execute().use { response ->
            Reply(response.code, runCatching { Json.parseToJsonElement(response.body.string()) }.getOrNull())
        }
    }

    private fun expectHttp(stage: String, reply: Reply, expected: Int) {
        assertEquals(stage, expected, reply.status)
    }

    private fun directRows(session: AuthSession): JsonArray {
        val reply = raw(supabase, "/rest/v1/rheomiq_app_state?select=id", session.accessToken)
        expectHttp("direct RLS read", reply, 200)
        return reply.body as? JsonArray ?: error("Direct RLS returned malformed rows")
    }

    private fun <T> authSuccess(stage: String, result: AuthResult<T>): T =
        (result as? AuthResult.Success<T>)?.value ?: error("$stage: auth failed (${(result as? AuthResult.Failure)?.kind})")
    private fun <T> lockSuccess(stage: String, result: NativeAppLockResult<T>): T =
        (result as? NativeAppLockResult.Success<T>)?.value ?: error("$stage: lock request failed (${(result as? NativeAppLockResult.Failure)?.kind}, HTTP ${(result as? NativeAppLockResult.Failure)?.httpStatus})")
    private fun <T> apiSuccess(stage: String, result: ApiResult<T>): T =
        (result as? ApiResult.Success<T>)?.value ?: error("$stage: finance request failed (${(result as? ApiResult.Failure)?.kind}, HTTP ${(result as? ApiResult.Failure)?.statusCode}, ${(result as? ApiResult.Failure)?.serverCode})")
    private fun expectGate(stage: String, result: ApiResult<*>, server: Boolean) {
        assertTrue(stage, result is ApiResult.Failure && result.kind == ApiFailureKind.APP_LOCK_REQUIRED &&
            if (server) result.statusCode == 423 else result.statusCode == null)
    }

    private suspend fun verify(owner: AuthSession, slot: String, expectedMode: String): NativeAppUnlockTicket {
        val challenge = lockSuccess("native challenge", lock.begin(owner))
        assertEquals(expectedMode, challenge.mode)
        // The JVM cannot access AndroidKeyStore. This runner-local synthetic
        // attested key executes the real HTTP verifier/DB path, not physical hardware.
        val process = ProcessBuilder(input("MYFINHUB_ISOLATED_TSX"), input("MYFINHUB_ISOLATED_SIGNER"),
            expectedMode, input("MYFINHUB_ISOLATED_KEY_DIR"), slot, challenge.nonce)
            .redirectError(File("/dev/null")).start()
        val proof = Json.parseToJsonElement(process.inputStream.bufferedReader().use { it.readText() }).jsonObject
        check(process.waitFor() == 0) { "Synthetic attestation generation failed" }
        val signature = proof.getValue("signature").jsonPrimitive.content
        val chain = (proof["chain"] as? JsonArray)?.map { it.jsonPrimitive.content }
        assertTrue("Forged signature never grants access",
            lock.complete(owner, challenge, "A".repeat(16), chain) is NativeAppLockResult.Failure)
        val ticket = lockSuccess("native proof", lock.complete(owner, challenge, signature, chain))
        assertTrue("Replayed nonce never grants access",
            lock.complete(owner, challenge, signature, chain) is NativeAppLockResult.Failure)
        return ticket
    }

    private fun expireFixture(session: String) {
        check(System.getenv("MYFINHUB_RUN_ISOLATED_LOCK_TEST") == "1")
        check(System.getenv("RUNNER_ENVIRONMENT") == "github-hosted" && System.getenv("GITHUB_ACTIONS") == "true")
        check(Regex("^[0-9a-fA-F-]{36}$").matches(session))
        val process = ProcessBuilder("docker", "exec", "-i", "supabase_db_rheomiq", "psql",
            "-U", "postgres", "-d", "postgres", "-v", "ON_ERROR_STOP=1")
            .redirectOutput(File("/dev/null")).redirectError(File("/dev/null")).start()
        process.outputStream.bufferedWriter().use {
            it.write("update private.myfinhub_android_local_sessions set expires_at=clock_timestamp()-interval '1 second' where session_id='$session' and token_hash is not null;")
        }
        check(process.waitFor() == 0) { "Disposable expiry fixture failed" }
    }

    private suspend fun enroll(aal1: AuthSession): Triple<AuthSession, String, String> {
        val response = raw(supabase, "/auth/v1/factors", aal1.accessToken, "POST",
            """{"factor_type":"totp","friendly_name":"Isolated native QA"}""")
        assertTrue("TOTP enrollment must succeed", response.status in 200..299)
        val data = response.body as? JsonObject ?: error("Missing enrollment data")
        val factor = data["id"]?.jsonPrimitive?.content ?: error("Missing factor ID")
        val secret = data["totp"]?.jsonObject?.get("secret")?.jsonPrimitive?.content ?: error("Missing factor secret")
        val challenge = authSuccess("native challenge", gateway.challengeTotp(aal1.accessToken, factor))
        val code = nextCode(secret, "")
        val owner = authSuccess("native AAL2", gateway.verifyTotp(aal1.accessToken, factor, challenge.id, code.toCharArray()))
        return Triple(owner, secret, code)
    }

    private suspend fun nextCode(secret: String, previous: String): String {
        repeat(35) {
            val code = totp(secret)
            // Avoid expiration at the end of a TOTP time window.
            if (code != previous && (System.currentTimeMillis() / 1000) % 30 < 23) {
                // The controlled cross-window TOTP pause can leave a closed
                // local server socket in the native client's idle pool. End
                // that test-only transport epoch before the next request,
                // without replacing the client or replaying any HTTP call.
                client.connectionPool.evictAll()
                return code
            }
            delay(1_000)
        }
        error("Fresh TOTP window unavailable")
    }

    private fun totp(secret: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val bits = secret.uppercase().trimEnd('=').map { char ->
            val digit = alphabet.indexOf(char)
            require(digit >= 0) { "Invalid test TOTP secret" }
            digit.toString(2).padStart(5, '0')
        }.joinToString("")
        val bytes = bits.chunked(8).filter { it.length == 8 }.map { it.toInt(2).toByte() }.toByteArray()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(bytes, "HmacSHA1"))
        val digest = mac.doFinal(ByteBuffer.allocate(8).putLong(System.currentTimeMillis() / 30_000L).array())
        val offset = digest.last().toInt() and 15
        val value = ByteBuffer.wrap(digest, offset, 4).int and 0x7fffffff
        return (value % 1_000_000).toString().padStart(6, '0')
    }
}



/**
 * Test-only call metrics on the exact disposable loopback finance routes.
 * Body byte counts are reported by OkHttp, not TCP/TLS wire totals.
 * No headers, payloads, URLs, identifiers or failure details leave the listener.
 */
private fun isolatedFinanceHttpListener(
    call: Call, transport: EventListener, large: Boolean = false,
): EventListener {
    val request = call.request()
    val url = request.url
    if (url.scheme != "http" || url.host != "127.0.0.1" || url.port != 4317 ||
        url.encodedQuery != null) return transport
    val route = when {
        request.method == "GET" && url.encodedPath == "/api/history" -> "HISTORY_GET"
        request.method == "GET" && url.encodedPath == "/api/data" -> "DATA_GET"
        request.method == "PUT" && url.encodedPath == "/api/data" -> "DATA_PUT"
        else -> return transport
    }
    return object : EventListener() {
        private var started = 0L
        private var status = 0
        private var sent = 0L
        private var received = 0L

        override fun callStart(call: Call) {
            started = System.nanoTime()
        }

        override fun requestBodyEnd(call: Call, byteCount: Long) {
            sent += byteCount
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            status = response.code
        }

        override fun responseBodyEnd(call: Call, byteCount: Long) {
            received += byteCount
        }

        override fun callEnd(call: Call) {
            if (status !in 200..299) return
            val micros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started)
            val marker = if (large) "ISOLATED_FINANCE_HTTP_LARGE" else "ISOLATED_FINANCE_HTTP"
            println("$marker=$route $micros $sent $received")
        }

        override fun callFailed(call: Call, ioe: IOException) {
            transport.callFailed(call, ioe)
        }
    }
}

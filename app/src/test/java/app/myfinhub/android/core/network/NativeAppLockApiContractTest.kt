package app.myfinhub.android.core.network

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.config.AppConfiguration
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAppLockApiContractTest {
    private val owner = AuthSession("synthetic-owner", "synthetic-refresh", 99999, "owner", AssuranceLevel.AAL2)
    private val token = "a".repeat(43)
    private val sig = "b".repeat(12)
    private fun api(server: MockWebServer) = NativeAppLockApi(
        AppConfiguration(server.url("/").toString().removeSuffix("/"),
            "https://project.supabase.test", "synthetic-key"), OkHttpClient(),
    )
    private fun MockWebServer.json(body: String, code: Int = 200) =
        enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun challengeIsBearerOnlyStrictAndNeverIncludesPinOrTicket() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = api(server)
            server.json("""{"ok":true,"mode":"enroll","nonce":"$token"}""")
            assertEquals(NativeAppLockResult.Success(NativeLockChallenge("enroll", token)), api.begin(owner))
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("/api/auth/app-lock-native", req.url.encodedPath)
            assertEquals("Bearer synthetic-owner", req.headers["Authorization"])
            assertNull(req.headers["Cookie"])
            assertNull(req.headers["X-MyFinHub-App-Unlock"])
            assertEquals("""{"action":"begin"}""", req.body!!.utf8())
            for (bad in listOf("{}", """{"ok":"true","mode":"enroll","nonce":"$token"}""",
                """{"ok":true,"mode":"invalid","nonce":"$token"}""",
                """{"ok":true,"mode":"enroll","nonce":"short"}""",
                """{"ok":true,"mode":"enroll","nonce":"$token","unlockToken":"$token"}""", " ".repeat(8193))) {
                server.json(bad)
                assertEquals(NativeAppLockFailure.MALFORMED_RESPONSE,
                    (api.begin(owner) as NativeAppLockResult.Failure).kind)
            }
        }
    }

    @Test fun completionBindsTheTicketToExactAal2OwnerAndBearer() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = api(server)
            server.json("""{"ok":true,"idleMinutes":5,"unlockToken":"$token"}""")
            val result = api.complete(owner, NativeLockChallenge("enroll", token), sig, listOf("leaf","root"))
            val ticket = (result as NativeAppLockResult.Success<NativeAppUnlockTicket>).value
            assertEquals(token, ticket.valueFor(owner))
            assertNull(ticket.valueFor(owner.copy(userId = "other")))
            assertNull(ticket.valueFor(owner.copy(accessToken = "rotated")))
            assertNull(ticket.valueFor(owner.copy(assuranceLevel = AssuranceLevel.AAL1)))
            assertFalse(result.toString().contains(token))
            val request = server.takeRequest()
            assertEquals("/api/auth/app-lock-native", request.url.encodedPath)
            assertEquals("""{"action":"complete","nonce":"$token","signature":"$sig","chain":["leaf","root"]}""", request.body!!.utf8())
            assertNull(request.headers["Cookie"])
            for (bad in listOf("""{"ok":false,"idleMinutes":5,"unlockToken":"$token"}""",
                """{"ok":true,"idleMinutes":1,"unlockToken":"$token"}""",
                """{"ok":true,"idleMinutes":"5","unlockToken":"$token"}""",
                """{"ok":true,"idleMinutes":5,"unlockToken":"bad"}""")) {
                server.json(bad)
                assertTrue(api.complete(owner, NativeLockChallenge("unlock", token), sig, null) is NativeAppLockResult.Failure)
            }
        }
    }

    @Test fun invalidCredentialsAndProofShapeNeverSendRequests() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = api(server)
            assertEquals(NativeAppLockFailure.MFA_REQUIRED,
                (api.begin(owner.copy(assuranceLevel = AssuranceLevel.AAL1)) as NativeAppLockResult.Failure).kind)
            assertEquals(NativeAppLockFailure.AUTH_REQUIRED,
                (api.begin(owner.copy(accessToken = "")) as NativeAppLockResult.Failure).kind)
            assertTrue(api.complete(owner, NativeLockChallenge("enroll", token), sig, null) is NativeAppLockResult.Failure)
            assertTrue(api.complete(owner, NativeLockChallenge("unlock", token), sig, listOf("leaf","root")) is NativeAppLockResult.Failure)
            assertTrue(api.complete(owner, NativeLockChallenge("unlock", "short"), sig, null) is NativeAppLockResult.Failure)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun revocationAndTouchAreExactSessionAndNeverFollowRedirect() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = api(server)
            val ticket = requireNotNull(NativeAppUnlockTicket.fromVerifiedResponse(token, owner))
            assertEquals(NativeAppLockFailure.WRONG_SESSION,
                (api.touch(owner.copy(accessToken = "other"), ticket) as NativeAppLockResult.Failure).kind)
            assertEquals(0, server.requestCount)
            server.json("""{"ok":true}""")
            assertEquals(NativeAppLockResult.Success(Unit), api.touch(owner, ticket))
            assertEquals("""{"action":"touch","unlockToken":"$token"}""", server.takeRequest().body!!.utf8())
            server.json("""{"ok":false}""")
            assertTrue(api.touch(owner, ticket) is NativeAppLockResult.Failure)
            server.takeRequest()
            server.json("""{"ok":false}""")
            assertEquals(NativeAppLockResult.Success(Unit), api.revoke(owner, ticket))
            assertEquals("""{"action":"revoke","unlockToken":"$token"}""", server.takeRequest().body!!.utf8())
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/unexpected").toString()).build())
            assertEquals(NativeAppLockResult.Failure(NativeAppLockFailure.UNAVAILABLE,302), api.begin(owner))
            assertEquals(4, server.requestCount)
        }
    }
}

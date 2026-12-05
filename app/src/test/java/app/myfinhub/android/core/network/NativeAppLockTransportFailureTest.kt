package app.myfinhub.android.core.network

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.config.AppConfiguration
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeAppLockTransportFailureTest {
    private val configuration = AppConfiguration("https://api.example.test", "https://auth.example.test", "synthetic-key")
    private val session = AuthSession("synthetic-bearer", "synthetic-refresh", 99999, "owner", AssuranceLevel.AAL2)
    private val nonce = "a".repeat(43)
    private val ticket = requireNotNull(NativeAppUnlockTicket.fromVerifiedResponse(nonce, session))

    @Test
    fun nativePostActionsNeverRetryTransportFailure() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = NativeAppLockApi(configuration, OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            throw IOException("Synthetic transport failure")
        }.build())
        val expected = NativeAppLockResult.Failure(NativeAppLockFailure.NETWORK)
        assertEquals(expected, api.begin(session))
        assertEquals(1, requests.size)
        assertEquals(expected, api.complete(session, NativeLockChallenge("unlock", nonce), "b".repeat(12), null))
        assertEquals(2, requests.size)
        assertEquals(expected, api.touch(session, ticket))
        assertEquals(3, requests.size)
        assertEquals(expected, api.revoke(session, ticket))
        assertEquals(4, requests.size)
        requests.forEach {
            assertEquals("POST", it.method)
            assertEquals("/api/auth/app-lock-native", it.url.encodedPath)
            assertEquals("Bearer synthetic-bearer", it.header("Authorization"))
        }
    }

    @Test
    fun nativeChallengeDoesNotRetryHttpDenial() = runBlocking {
        var calls = 0
        val api = NativeAppLockApi(configuration, OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(401).message("synthetic")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }.build())
        assertEquals(NativeAppLockResult.Failure(NativeAppLockFailure.AUTH_REQUIRED, 401), api.begin(session))
        assertEquals(1, calls)
    }
}

package app.myfinhub.android.feature.auth

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthFactor
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.security.PinAttemptStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BankSmsAuthOwnerBoundaryTest {
    private val session = AuthSession("synthetic-access", "synthetic-refresh", 99_999,
        "synthetic-owner", AssuranceLevel.AAL2)

    @Test fun transientLoadingDoesNotRevokePreviouslyConsentedOwner() {
        val calls = mutableListOf<String?>()
        reconcileBankSmsAuthenticationState(AuthShellUiState.Loading) { calls.add(it) }
        assertTrue(calls.isEmpty())
    }

    @Test fun allDefinitiveStatesReconcileExactlyTheirOwnerOrLogoutBeforePresentation() {
        val calls = mutableListOf<String?>()
        val states = listOf(
            AuthShellUiState.Ready(session),
            AuthShellUiState.Ready(session, offline = true),
            AuthShellUiState.Locked(session, false, PinAttemptStatus(true, 5)),
            AuthShellUiState.NativeUnavailable(session, "synthetic"),
            AuthShellUiState.PinEnrollment(session),
            AuthShellUiState.Mfa(session, AuthFactor("synthetic-factor", "totp", "verified")),
            AuthShellUiState.Ready(session.copy(userId = "other-synthetic-owner")),
            AuthShellUiState.Login(),
            AuthShellUiState.Unconfigured("synthetic"),
        )
        states.forEach { state -> reconcileBankSmsAuthenticationState(state) { calls.add(it) } }
        assertEquals(List(6) { session.userId } + listOf("other-synthetic-owner", null, null), calls)
    }
}

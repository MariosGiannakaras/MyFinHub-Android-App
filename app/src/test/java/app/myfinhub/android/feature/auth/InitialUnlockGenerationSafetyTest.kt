package app.myfinhub.android.feature.auth

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import app.myfinhub.android.core.security.PinAttemptStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InitialUnlockGenerationSafetyTest {
    private val session = AuthSession(
        userId = "owner-synthetic",
        accessToken = "access-synthetic",
        refreshToken = "refresh-synthetic",
        expiresAtEpochSeconds = 10_000,
        assuranceLevel = AssuranceLevel.AAL2,
    )
    private val locked = AuthShellUiState.Locked(
        session = session, showPin = true,
        pinStatus = PinAttemptStatus(allowed = true, attemptsRemaining = 5),
    )

    @Test fun onlyCurrentLockedSessionMayFinishAnInFlightPinCheck() {
        assertTrue(mayResumeLockedAuth(session, locked, 7L, 7L))
        assertFalse(mayResumeLockedAuth(session, locked, 7L, 8L))
        assertFalse(mayResumeLockedAuth(session, locked.copy(session = session.copy(
            userId = "another-owner",
        )), 7L, 7L))
        assertFalse(mayResumeLockedAuth(session, locked.copy(session = session.copy(
            accessToken = "refreshed-bearer",
        )), 7L, 7L))
        assertFalse(mayResumeLockedAuth(session, AuthShellUiState.Loading, 7L, 7L))
        assertFalse(mayResumeLockedAuth(session, AuthShellUiState.Login(), 7L, 7L))
    }

    @Test fun promptCallbackMustMatchExactForegroundLockChallenge() {
        val first = locked.copy(challengeId = 4L)
        val next = first.copy(challengeId = 5L)
        assertSame(first, currentLocalLockChallenge(first, 4L, true))
        assertNull(currentLocalLockChallenge(first, 4L, false))
        assertNull(currentLocalLockChallenge(next, 4L, true))
        assertSame(next, currentLocalLockChallenge(next, 5L, true))
        assertNull(currentLocalLockChallenge(next.copy(
            session = session.copy(userId = "different-owner"), challengeId = 6L,
        ), 5L, true))
        assertNull(currentLocalLockChallenge(AuthShellUiState.Loading, 4L, true))
        assertNull(currentLocalLockChallenge(AuthShellUiState.Login(), 4L, true))
        assertNull(currentLocalLockChallenge(AuthShellUiState.Ready(session), 4L, true))
    }

    @Test fun singleFlightGateRejectsRepeatAndLateCompletionAndAllowsFreshAttempt() {
        val gate = LocalUnlockAttemptGate()
        val first = requireNotNull(gate.begin())
        assertTrue(gate.isBusy)
        assertNull(gate.begin())
        assertFalse(gate.finish(Any()))
        assertTrue(gate.isBusy)
        assertTrue(gate.finish(first))
        assertFalse(gate.isBusy)
        val second = requireNotNull(gate.begin())
        assertFalse(gate.finish(first))
        assertTrue(gate.invalidate())
        assertFalse(gate.invalidate())
        val third = requireNotNull(gate.begin())
        assertFalse(gate.finish(second))
        assertTrue(gate.isBusy)
        assertTrue(gate.finish(third))
        assertFalse(gate.isBusy)
    }

    @Test fun delayedInitialUnlockCannotPublishAfterLogoutOrNewAuthGeneration() {
        assertTrue(mayPublishInitialUnlock(AuthShellUiState.Loading, 2L, 2L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Loading, 2L, 3L))
        assertFalse(mayPublishInitialUnlock(locked, 2L, 2L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Login(), 2L, 2L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Ready(session), 2L, 2L))
    }

    @Test fun stalePasswordResponseCannotPublishAfterLogoutOrNewAuthentication() {
        // Login and TOTP callbacks now use this same epoch and Loading-state gate,
        // rather than allowing a cancelled network response to reopen a previous UI.
        assertTrue(mayPublishInitialUnlock(AuthShellUiState.Loading, 17L, 17L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Loading, 17L, 18L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Login(), 17L, 17L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Ready(session), 17L, 17L))
    }

    @Test fun staleTotpResponseCannotRestoreAnOldMfaOrReadyState() {
        assertTrue(mayPublishInitialUnlock(AuthShellUiState.Loading, 23L, 23L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Loading, 23L, 24L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Mfa(
            session = session.copy(accessToken = "fresh-owner-token"),
            factor = app.myfinhub.android.core.auth.AuthFactor(
                id = "synthetic-factor", type = "totp", status = "verified",
                friendlyName = "Authenticator",
            ),
        ), 23L, 23L))
        assertFalse(mayPublishInitialUnlock(AuthShellUiState.Ready(session), 23L, 23L))
    }

    @Test fun pinEnrollmentCannotReopenFinanceAfterSessionTransition() {
        val enrolling = AuthShellUiState.PinEnrollment(session = session)
        assertTrue(mayFinishPinEnrollment(session, enrolling, 4L, 4L))
        assertFalse(mayFinishPinEnrollment(session, enrolling, 4L, 5L))
        assertFalse(mayFinishPinEnrollment(session, AuthShellUiState.Loading, 4L, 4L))
        assertFalse(mayFinishPinEnrollment(session, AuthShellUiState.Login(), 4L, 4L))
        assertFalse(mayFinishPinEnrollment(session, AuthShellUiState.PinEnrollment(
            session = session.copy(accessToken = "new-bearer"),
        ), 4L, 4L))
    }
}

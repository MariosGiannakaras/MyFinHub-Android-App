package app.myfinhub.android.feature.auth

import app.myfinhub.android.core.auth.AssuranceLevel
import app.myfinhub.android.core.auth.AuthSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SharedUnlockDestinationTest {
    @Test fun enabledAlwaysUsesCanonicalPinWithoutLegacyUnlock() {
        for (setup in listOf(false, true)) for (enrolled in listOf(false, true)) {
            assertEquals(SharedUnlockDestination.SHARED_PIN, sharedUnlockDestination(true, setup, enrolled))
        }
    }

    @Test fun disabledCannotUnlockFinanceOrConfigureFromStoredBearerAlone() {
        assertEquals(SharedUnlockDestination.SETUP, sharedUnlockDestination(false, true, false))
        assertEquals(SharedUnlockDestination.SETUP, sharedUnlockDestination(false, true, true))
        assertEquals(SharedUnlockDestination.LEGACY_PROOF, sharedUnlockDestination(false, false, true))
        assertEquals(SharedUnlockDestination.FRESH_LOGIN, sharedUnlockDestination(false, false, false))
    }
    @Test fun staleOrBackgroundSharedActionsCannotSubmitForAnotherChallenge() {
        val session = AuthSession("synthetic-access", "synthetic-refresh", 99999, "owner", AssuranceLevel.AAL2)
        val old = AuthShellUiState.SharedLocked(session, requiresPin = true, challengeId = 1)
        val current = old.copy(challengeId = 2)
        assertSame(current, currentSharedLockChallenge(current, 2, true))
        assertNull(currentSharedLockChallenge(current, 1, true))
        assertNull(currentSharedLockChallenge(current, 2, false))
        assertNull(currentSharedLockChallenge(current.copy(busy = true), 2, true))
        assertNull(currentSharedLockChallenge(AuthShellUiState.Ready(session), 2, true))
    }
}


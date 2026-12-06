package app.myfinhub.android.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalPinDestinationTest {
    @Test fun anExistingLocalPinIsPreservedAcrossUpgradeAndFreshAuthentication() {
        for (fresh in listOf(false, true)) for (foreground in listOf(false, true)) {
            assertEquals(LocalPinDestination.UNLOCK, localPinDestination(true, fresh, foreground))
        }
    }

    @Test fun ambientStoredSessionCannotCreateNewPin() {
        assertEquals(LocalPinDestination.REAUTHENTICATE, localPinDestination(false, false, true))
        assertEquals(LocalPinDestination.REAUTHENTICATE, localPinDestination(false, true, false))
    }

    @Test fun onlyFreshForegroundAccountAuthenticationCanSetUpLocalPin() {
        assertEquals(LocalPinDestination.ENROLL, localPinDestination(false, true, true))
    }
}

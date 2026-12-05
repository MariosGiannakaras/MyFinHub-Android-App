package app.myfinhub.android.feature.auth

import app.myfinhub.android.core.network.SharedBiometricStatus
import app.myfinhub.android.core.security.BiometricCapability
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedBiometricOptionsTest {
    @Test fun noBackendOrUnavailableStatusNeverOffersUnlockOrEnrollment() {
        val unavailable = SharedBiometricOptions(unavailable = SharedBiometricUnavailable.SERVER_UNAVAILABLE)
        for (status in listOf(null, SharedBiometricStatus(false, false), SharedBiometricStatus(false, true))) {
            assertEquals(unavailable, resolveSharedBiometricOptions(BiometricCapability.AVAILABLE, status, true))
        }
    }

    @Test fun deviceUnavailableAndNoEnrollmentAreDistinctEvenWithServerTrust() {
        val enrolled = SharedBiometricStatus(true, true)
        assertEquals(SharedBiometricOptions(unavailable = SharedBiometricUnavailable.DEVICE_NOT_ENROLLED),
            resolveSharedBiometricOptions(BiometricCapability.NOT_ENROLLED, enrolled, true))
        assertEquals(SharedBiometricOptions(unavailable = SharedBiometricUnavailable.DEVICE_UNAVAILABLE),
            resolveSharedBiometricOptions(BiometricCapability.UNAVAILABLE, enrolled, true))
    }

    @Test fun unlockRequiresBothServerEnrollmentAndExistingLocalKey() {
        assertEquals(SharedBiometricOptions(canEnroll = true),
            resolveSharedBiometricOptions(BiometricCapability.AVAILABLE, SharedBiometricStatus(true, false), true))
        assertEquals(SharedBiometricOptions(canEnroll = true),
            resolveSharedBiometricOptions(BiometricCapability.AVAILABLE, SharedBiometricStatus(true, true), false))
        assertEquals(SharedBiometricOptions(canEnroll = true, canUnlock = true),
            resolveSharedBiometricOptions(BiometricCapability.AVAILABLE, SharedBiometricStatus(true, true), true))
    }

    @Test fun setupOptInDoesNotUnlockBeforePinAndServerChecks() {
        assertEquals(SharedBiometricOptions(canEnroll = true),
            resolveSharedBiometricOptions(BiometricCapability.AVAILABLE, null, false, settingUpPin = true))
        assertEquals(SharedBiometricOptions(unavailable = SharedBiometricUnavailable.DEVICE_NOT_ENROLLED),
            resolveSharedBiometricOptions(BiometricCapability.NOT_ENROLLED, null, false, settingUpPin = true))
    }
}

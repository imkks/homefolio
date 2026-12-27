package com.homefolio.app.security

import org.junit.jupiter.api.Assertions.assertEquals
import androidx.biometric.BiometricManager
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Fresh installs must never see a biometric prompt before first-run. */
class AppLockDecisionTest {

    @Test
    fun `not onboarded never locks, even if policy enabled or unloaded`() {
        assertEquals(false, initialLockState(onboarded = false, privacyLoaded = true, policyEnabled = true))
        assertEquals(false, initialLockState(onboarded = false, privacyLoaded = false, policyEnabled = true))
    }

    @Test
    fun `unknown onboarding or unloaded policy waits`() {
        assertNull(initialLockState(onboarded = null, privacyLoaded = true, policyEnabled = true))
        assertNull(initialLockState(onboarded = true, privacyLoaded = false, policyEnabled = true))
    }

    @Test
    fun `only nothing-enrolled unlocks, temporary failures stay locked`() {
        // Regression: every non-SUCCESS canAuthenticate result used to
        // unlock the app, so a transient hardware fault bypassed app
        // lock entirely.
        assertEquals(
            AuthAvailability.AVAILABLE,
            authAvailability(BiometricManager.BIOMETRIC_SUCCESS),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_UNLOCK,
            authAvailability(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_UNLOCK,
            authAvailability(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_STAY_LOCKED,
            authAvailability(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_STAY_LOCKED,
            authAvailability(BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_STAY_LOCKED,
            authAvailability(BiometricManager.BIOMETRIC_STATUS_UNKNOWN),
        )
        assertEquals(
            AuthAvailability.UNAVAILABLE_STAY_LOCKED,
            authAvailability(-999),
        )
    }

    @Test
    fun `onboarded locks iff policy enabled`() {
        assertEquals(true, initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = true))
        assertEquals(false, initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = false))
    }

    @Test
    fun `device credential method does not accept biometrics`() {
        val credentialOnly =
            authenticatorsFor(com.homefolio.privacy.LockMethod.DEVICE_CREDENTIAL)
        assertEquals(
            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            credentialOnly,
        )
        assertNull(authenticatorsFor(com.homefolio.privacy.LockMethod.NONE))
        assertEquals(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            authenticatorsFor(
                com.homefolio.privacy.LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL,
            ),
        )
    }
}

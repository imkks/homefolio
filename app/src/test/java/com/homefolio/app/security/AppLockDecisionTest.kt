package com.homefolio.app.security

import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `onboarded locks iff policy enabled`() {
        assertEquals(true, initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = true))
        assertEquals(false, initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = false))
    }
}

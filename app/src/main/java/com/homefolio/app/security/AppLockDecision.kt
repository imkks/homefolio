package com.homefolio.app.security

import androidx.biometric.BiometricManager

/**
 * Cold-start app-lock decision, kept pure for unit tests.
 *
 * Returns the locked state to apply, or null to keep waiting:
 * - Not onboarded yet (fresh install / first-run): never prompt —
 *   there is no user data to protect and a biometric prompt before
 *   first-run is a dead end. Applies even before privacy settings load.
 * - Onboarded unknown, or privacy policy not loaded yet: wait (the UI
 *   shows the lock screen meanwhile, so nothing flashes unlocked).
 * - Onboarded: locked iff the policy enables app lock.
 */
internal fun initialLockState(
    onboarded: Boolean?,
    privacyLoaded: Boolean,
    policyEnabled: Boolean,
): Boolean? = when {
    onboarded == false -> false
    onboarded == null || !privacyLoaded -> null
    else -> policyEnabled
}

/** What to do when [BiometricManager.canAuthenticate] does not succeed. */
internal enum class AuthAvailability {
    /** Prompt can be shown. */
    AVAILABLE,

    /**
     * Nothing enrolled to verify against (no biometric, no device
     * credential, or no hardware): the caller must not lock the user
     * out of their own data, so it unlocks and surfaces this honestly.
     */
    UNAVAILABLE_UNLOCK,

    /**
     * Temporary/unknown failure (hardware busy or unavailable, security
     * update required, OEM error): stay locked and let the user retry.
     * Unlocking here would turn any transient biometric fault into a
     * complete app-lock bypass.
     */
    UNAVAILABLE_STAY_LOCKED,
}

internal fun authAvailability(canAuthenticateResult: Int): AuthAvailability = when (
    canAuthenticateResult
) {
    BiometricManager.BIOMETRIC_SUCCESS -> AuthAvailability.AVAILABLE
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
    -> AuthAvailability.UNAVAILABLE_UNLOCK
    else -> AuthAvailability.UNAVAILABLE_STAY_LOCKED
}

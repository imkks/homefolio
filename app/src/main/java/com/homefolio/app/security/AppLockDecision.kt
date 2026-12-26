package com.homefolio.app.security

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

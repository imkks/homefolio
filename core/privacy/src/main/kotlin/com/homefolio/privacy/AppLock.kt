package com.homefolio.privacy

import java.time.Duration
import java.time.Instant

enum class LockMethod { NONE, DEVICE_CREDENTIAL, BIOMETRIC_OR_DEVICE_CREDENTIAL }

/**
 * App-lock policy model. The Android layer enforces it (BiometricPrompt /
 * device credential, FLAG_SECURE, recents exclusion); this module only
 * decides. Defaults favour privacy: lock on, short timeout, hide recents.
 */
data class AppLockPolicy(
    val method: LockMethod = LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL,
    val autoLockAfter: Duration = Duration.ofMinutes(1),
    /** Blank the recents thumbnail / block screenshots (FLAG_SECURE). */
    val hideInRecents: Boolean = true,
    // No maskAmountsWhileLocked knob: the lock screen replaces the
    // whole content tree, so amounts are never composed while locked
    // — masking is unconditional and a toggle would be a lie. The DB
    // column / backup field of that name remain for compatibility and
    // are always written true.
) {
    init {
        require(!autoLockAfter.isNegative) { "autoLockAfter must be >= 0 (0 = lock immediately)" }
    }

    val isEnabled: Boolean get() = method != LockMethod.NONE

    /**
     * Should the app demand authentication on returning to foreground?
     * [backgroundedAt] null means cold start (always lock if enabled).
     */
    fun shouldLock(backgroundedAt: Instant?, now: Instant): Boolean {
        if (!isEnabled) return false
        if (backgroundedAt == null) return true
        return !now.isBefore(backgroundedAt.plus(autoLockAfter))
    }

    companion object {
        val OFF = AppLockPolicy(method = LockMethod.NONE, hideInRecents = false)
        val STRICT = AppLockPolicy(autoLockAfter = Duration.ZERO)
    }
}

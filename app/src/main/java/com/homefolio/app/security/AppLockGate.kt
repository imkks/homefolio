package com.homefolio.app.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton

/**
 * Unlock screen in Midnight Champagne. Amounts and holdings are never
 * composed behind it — MainActivity swaps the whole content tree, so
 * nothing sensitive exists in the hierarchy while locked.
 *
 * The one bright moment is the double-arch mark with its lamp dot, drawn
 * as thin lines; everything else is quiet. No dingbat house glyph.
 */
@Composable
fun LockScreen(
    errorMessage: String?,
    authenticating: Boolean = false,
    onUnlockClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
        contentAlignment = Alignment.Center,
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HfShape.PageMargin, vertical = 48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(
            modifier = Modifier
.size(HfShape.ArchMarkLarge),
        )
        Spacer(Modifier.height(HfSpace.Xxl))
        Text(
            text = "Homefolio",
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() },
            style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = "Your family's wealth, kept at home",
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth(),
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Unlock with fingerprint, face or your device PIN",
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth(),
            style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Xl))
        Text(
            text = errorMessage ?: " ",
            // Reserved height: a multi-line biometric error must
            // not shove the Unlock button down when it appears.
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .then(
                    if (errorMessage != null) {
                        Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
                    } else {
                        Modifier
                    }
                ),
            style = HfTextStyles.BodySmall.copy(
                color = if (errorMessage != null) {
                    HfColors.LossRose
                } else {
                    HfColors.Background
                },
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Xxxl))
        PrimaryButton(
            text = if (authenticating) "Checking" else "Unlock",
            enabled = !authenticating,
            onClick = onUnlockClick,
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth(),
        )
    }
    }
}

/**
 * BiometricPrompt with device-credential fallback (PIN/pattern/password).
 *
 * Returns false via [onUnavailable] when the phone has no biometric and
 * no device credential enrolled — there is nothing to authenticate
 * against, so the caller must not lock the user out; it should surface
 * that honestly and let them turn app lock off in Privacy centre.
 */
/**
 * Guards against stacked prompts: the lock screen auto-prompts on
 * composition and the Unlock button prompts on tap, so a fast double
 * tap (or a relock while a prompt is up) must not create a second
 * [BiometricPrompt]. Reset on every terminal callback.
 */
private val promptInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

/**
 * Authenticators for a lock [LockMethod], or null when no prompt may
 * be shown. DEVICE_CREDENTIAL means device credential ONLY — a
 * restored policy choosing it must not silently accept biometrics.
 */
internal fun authenticatorsFor(
    method: com.homefolio.privacy.LockMethod,
): Int? = when (method) {
    com.homefolio.privacy.LockMethod.NONE -> null
    com.homefolio.privacy.LockMethod.DEVICE_CREDENTIAL -> DEVICE_CREDENTIAL
    com.homefolio.privacy.LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL ->
        BIOMETRIC_WEAK or DEVICE_CREDENTIAL
}

fun authenticate(
    activity: FragmentActivity,
    method: com.homefolio.privacy.LockMethod =
        com.homefolio.privacy.LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
    onUnavailable: (String) -> Unit,
) {
    val authenticators = authenticatorsFor(method)
    if (authenticators == null) {
        // Lock disabled between composition and tap: nothing to verify.
        onSuccess()
        return
    }
    if (!promptInFlight.compareAndSet(false, true)) {
        // Every path callbacks exactly once: a busy prompt must not
        // leave the caller's authenticating flag set forever.
        onError("Unlock is already in progress. Wait for the prompt, then try again.")
        return
    }
    // canAuthenticate can throw on some OEM builds; never let it crash
    // the unlock path. A throw is a temporary/unknown failure, NOT
    // "nothing enrolled" — stay locked (onError) rather than unlocking.
    val canAuthenticate = runCatching {
        BiometricManager.from(activity).canAuthenticate(authenticators)
    }.getOrElse { error ->
        promptInFlight.set(false)
        onError(
            "App lock could not check this phone's fingerprint, face or PIN. " +
                "Wait a moment and try Unlock again.",
        )
        return
    }
    when (authAvailability(canAuthenticate)) {
        AuthAvailability.AVAILABLE -> Unit
        AuthAvailability.UNAVAILABLE_UNLOCK -> {
            promptInFlight.set(false)
            onUnavailable(
                "No fingerprint, face or device PIN is set up on this phone, " +
                    "so app lock cannot verify you. Set a device PIN in Android " +
                    "Settings, or turn app lock off in Privacy centre.",
            )
            return
        }
        AuthAvailability.UNAVAILABLE_STAY_LOCKED -> {
            promptInFlight.set(false)
            onError(
                "Biometrics are temporarily unavailable on this phone. " +
                    "Wait a moment and try Unlock again.",
            )
            return
        }
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                promptInFlight.set(false)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                promptInFlight.set(false)
                // Cancel/negative-button are terminal too: callback so
                // authenticating resets and Unlock re-enables (the
                // dead-end lock bug).
                if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                ) {
                    onError("Unlock cancelled. Tap Unlock to try again.")
                } else {
                    onError(errString.toString() + " Try Unlock again.")
                }
            }
            // onAuthenticationFailed: prompt stays up for another try.
        },
    )
    val builder = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock Homefolio")
        .setSubtitle("Use fingerprint, face or your device PIN")
        .setConfirmationRequired(false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setAllowedAuthenticators(authenticators)
    } else {
        // Pre-API 30 BiometricPrompt cannot restrict to device
        // credential only; the legacy flag allows credential fallback
        // alongside biometrics. Documented limitation on API 26-29:
        // DEVICE_CREDENTIAL also accepts an enrolled biometric there.
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    runCatching { prompt.authenticate(builder.build()) }
        .onFailure {
            // Prompt failed to start (e.g. activity not resumed): stay
            // locked and retryable, never unlock on a start failure.
            promptInFlight.set(false)
            onError(
                "App lock could not start on this phone. " +
                    "Bring Homefolio to the front and try Unlock again.",
            )
        }
}

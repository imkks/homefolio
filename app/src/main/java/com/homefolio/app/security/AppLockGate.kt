package com.homefolio.app.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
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
    onUnlockClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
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
                .size(width = 72.dp, height = 88.dp)
                .semantics { contentDescription = "Homefolio is locked" },
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = "Homefolio",
            modifier = Modifier.semantics { heading() },
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Your family's wealth, kept at home",
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 15.sp,
            lineHeight = 24.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Unlock with fingerprint, face or your device PIN",
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        if (errorMessage != null) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = errorMessage,
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .semantics { liveRegion = LiveRegionMode.Assertive },
                color = HfColors.LossRose,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(32.dp))
        PrimaryButton(
            text = "Unlock",
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onUnlockClick()
            },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 400.dp),
        )
    }
    }
}

/** Signature double arch with a champagne lamp dot, drawn locally. */
@Composable
internal fun DoubleArchMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        fun arch(inset: Float, color: Color) {
            val path = Path().apply {
                moveTo(inset, size.height - stroke)
                lineTo(inset, size.height * 0.44f)
                quadraticTo(inset, inset, size.width / 2f, inset)
                quadraticTo(size.width - inset, inset, size.width - inset, size.height * 0.44f)
                lineTo(size.width - inset, size.height - stroke)
            }
            drawPath(path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        arch(stroke, HfColors.Champagne)
        arch(size.width * 0.18f, HfColors.Hairline)
        drawCircle(
            color = HfColors.Champagne,
            radius = 3.dp.toPx(),
            center = Offset(size.width / 2f, size.height * 0.60f),
        )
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
fun authenticate(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
    onUnavailable: (String) -> Unit,
) {
    val authenticators = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    // canAuthenticate can throw on some OEM builds; never let it crash
    // the unlock path — report unavailable instead.
    val canAuthenticate = runCatching {
        BiometricManager.from(activity).canAuthenticate(authenticators)
    }.getOrElse { error ->
        onUnavailable(
            "App lock could not check this phone's biometrics: " +
                (error.message ?: error.javaClass.simpleName),
        )
        return
    }
    if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) {
        onUnavailable(
            "No fingerprint, face or device PIN is set up on this phone, " +
                "so app lock cannot verify you. Set a device PIN in Android " +
                "Settings, or turn app lock off in Privacy centre.",
        )
        return
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                ) {
                    onError(errString.toString())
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
        // Pre-API 30: device-credential fallback via the legacy flag.
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    runCatching { prompt.authenticate(builder.build()) }
        .onFailure {
            onUnavailable(
                "App lock could not start on this phone: " +
                    (it.message ?: it.javaClass.simpleName),
            )
        }
}

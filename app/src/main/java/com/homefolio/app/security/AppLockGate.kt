package com.homefolio.app.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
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
 */
@Composable
fun LockScreen(
    errorMessage: String?,
    onUnlockClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background)
            .padding(horizontal = HfShape.PageMargin, vertical = 48.dp)
            .semantics { contentDescription = "Homefolio is locked" },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "⌂",
            color = HfColors.Champagne,
            fontFamily = HfType.Display,
            fontSize = 44.sp,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Homefolio",
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Your family's wealth, kept at home.\nUnlock to continue.",
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            textAlign = TextAlign.Center,
        )
        if (errorMessage != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = errorMessage,
                color = HfColors.LossRose,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(32.dp))
        PrimaryButton(text = "Unlock", onClick = onUnlockClick)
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
    val canAuthenticate = BiometricManager.from(activity).canAuthenticate(authenticators)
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
    prompt.authenticate(builder.build())
}

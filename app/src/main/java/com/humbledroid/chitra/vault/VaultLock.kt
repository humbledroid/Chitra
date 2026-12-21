package com.humbledroid.chitra.vault

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * The vault unlocks with whatever already protects the phone: fingerprint, face,
 * or the screen-lock PIN/pattern/password. No separate Chitra PIN to forget or leak.
 */
object VaultLock {

    fun isAvailable(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /**
     * Android 10+: system biometric prompt with screen-lock fallback.
     * Older: the confirm-credential screen, launched through [legacyLauncher].
     */
    fun authenticate(activity: Activity, legacyLauncher: (Intent) -> Unit, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val keyguard = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent("Unlock vault", null)
            if (intent == null) onResult(false) else legacyLauncher(intent)
            return
        }
        val builder = BiometricPrompt.Builder(activity)
            .setTitle("Unlock vault")
            .setSubtitle("Chitra")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        builder.build().authenticate(
            CancellationSignal(),
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
            },
        )
    }
}

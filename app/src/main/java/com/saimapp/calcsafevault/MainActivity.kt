package com.saimapp.calcsafevault

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

class MainActivity : FragmentActivity() {
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusText = TextView(this).apply {
            text = "Android security foundation\n\nThis is a development test. Your existing browser Vault is unchanged."
            textSize = 18f
            setPadding(32, 40, 32, 24)
        }

        val testButton = Button(this).apply {
            text = "Test fingerprint / biometrics"
            setOnClickListener { startBiometricKeyTest() }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(statusText)
            addView(testButton)
        }

        setContentView(layout)
    }

    private fun startBiometricKeyTest() {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        val biometricManager = BiometricManager.from(this)

        if (biometricManager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            statusText.text = "A strong biometric sensor is not enrolled or available on this device."
            return
        }

        val cipher = try {
            VaultKeyManager.createCipherForBiometric()
        } catch (error: Exception) {
            statusText.text = "Could not prepare the Android Keystore test: ${error.message}"
            return
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Authenticate to use the protected test key")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authenticatedCipher = result.cryptoObject?.cipher
                    statusText.text = try {
                        val proof = authenticatedCipher?.doFinal(
                            "CalcSafe Keystore test".toByteArray(Charsets.UTF_8)
                        )
                        if (proof != null) {
                            "Biometric authentication and Android Keystore test succeeded.\n\nNo gallery files are connected yet."
                        } else {
                            "Authentication succeeded, but the protected test operation did not complete."
                        }
                    } catch (error: Exception) {
                        "Protected test operation failed: ${error.message}"
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    statusText.text = "Biometric test cancelled or unavailable: $errString"
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )

        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }
}

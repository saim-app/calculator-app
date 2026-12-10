package com.saimapp.calcsafevault

import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

class MainActivity : FragmentActivity() {
    private lateinit var statusText: TextView
    private lateinit var privateMediaStore: PrivateMediaStore
    private var selectedUri: Uri? = null

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            authenticateForImport()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        privateMediaStore = PrivateMediaStore(this)

        statusText = TextView(this).apply {
            text = "CalcSafe Vault — Android development\n\nChoose a photo or video to create an encrypted copy in app-private storage. The original file will not be deleted."
            textSize = 17f
            setPadding(24, 32, 24, 24)
        }

        val importButton = Button(this).apply {
            text = "Choose photo or video"
            setOnClickListener { openFile.launch(arrayOf("image/*", "video/*")) }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
            addView(statusText)
            addView(importButton)
        }
        setContentView(layout)
    }

    private fun authenticateForImport() {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        val manager = BiometricManager.from(this)
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            statusText.text = "A strong fingerprint/biometric is not available or enrolled. No file was imported."
            selectedUri = null
            return
        }

        val cipher = try {
            VaultKeyManager.createEncryptCipher()
        } catch (error: Exception) {
            statusText.text = "Could not prepare secure storage: ${error.message}"
            selectedUri = null
            return
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Confirm to encrypt a private copy")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()

        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val uri = selectedUri
                    selectedUri = null
                    val authorizedCipher = result.cryptoObject?.cipher
                    if (uri == null || authorizedCipher == null) {
                        statusText.text = "Authentication completed, but no file was imported."
                        return
                    }
                    try {
                        val item = privateMediaStore.importEncrypted(uri, contentResolver, authorizedCipher)
                        statusText.text = "Encrypted copy saved in private app storage.\n\nFile: ${item.displayName}\nType: ${item.mimeType}\nSHA-256 of source: ${item.sha256}\n\nThe original file was NOT deleted. Gallery hiding and restore are not connected yet."
                    } catch (error: Exception) {
                        statusText.text = "Import failed. No original file was deleted.\n${error.message}"
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    selectedUri = null
                    statusText.text = "Import cancelled: $errString"
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }
}

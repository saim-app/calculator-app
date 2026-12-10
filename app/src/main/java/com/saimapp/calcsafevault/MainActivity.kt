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
import java.text.DateFormat
import java.util.Date

class MainActivity : FragmentActivity() {
    private lateinit var statusText: TextView
    private lateinit var savedItemsText: TextView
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
            text = "CalcSafe Vault — Android development\n\nChoose a photo or video to save an encrypted copy. The original file will NOT be deleted."
            textSize = 17f
            setPadding(24, 32, 24, 16)
        }
        savedItemsText = TextView(this).apply {
            textSize = 15f
            setPadding(24, 16, 24, 16)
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
            addView(savedItemsText)
        }
        setContentView(layout)
        refreshSavedItems()
    }

    private fun refreshSavedItems() {
        val items = try {
            privateMediaStore.listItems()
        } catch (error: Exception) {
            savedItemsText.text = "Could not read saved Vault list: ${error.message}"
            return
        }

        savedItemsText.text = if (items.isEmpty()) {
            "Saved Vault items\n\nNo saved files yet."
        } else {
            buildString {
                append("Saved Vault items (${items.size})\n\n")
                items.forEachIndexed { index, item ->
                    append("${index + 1}. ${item.displayName}\n")
                    append("Type: ${item.mimeType}\n")
                    append("Saved: ${DateFormat.getDateTimeInstance().format(Date(item.createdAt))}\n\n")
                }
                append("These are encrypted copies. Original files remain in the phone Gallery.")
            }
        }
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
                        statusText.text = "Encrypted copy and saved record created.\nFile: ${item.displayName}\n\nThe original file was NOT deleted."
                        refreshSavedItems()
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

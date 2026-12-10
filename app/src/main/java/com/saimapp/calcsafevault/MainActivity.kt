package com.saimapp.calcsafevault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : FragmentActivity() {
    private lateinit var statusText: TextView
    private lateinit var savedItemsLayout: LinearLayout
    private lateinit var previewImage: ImageView
    private lateinit var previewVideo: VideoView
    private lateinit var privateMediaStore: PrivateMediaStore
    private var selectedUri: Uri? = null
    private var pendingPreviewItem: PrivateMediaStore.Item? = null
    private var previewFile: File? = null
    private var previewBitmap: Bitmap? = null

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            authenticateForImport()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        privateMediaStore = PrivateMediaStore(this)
        removeStalePlaintextPreviews()

        statusText = TextView(this).apply {
            text = "CalcSafe Vault — Android development\n\nChoose a photo or video to save an encrypted copy. The original file will NOT be deleted."
            textSize = 17f
            setPadding(24, 32, 24, 16)
        }
        savedItemsLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
        }
        previewImage = ImageView(this).apply {
            adjustViewBounds = true
            visibility = View.GONE
            contentDescription = "Verified private image preview"
        }
        previewVideo = VideoView(this).apply {
            visibility = View.GONE
        }

        val importButton = Button(this).apply {
            text = "Choose photo or video"
            setOnClickListener { openFile.launch(arrayOf("image/*", "video/*")) }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
            addView(statusText)
            addView(importButton)
            addView(savedItemsLayout)
            addView(previewImage)
            addView(previewVideo)
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        setContentView(scrollView)
        refreshSavedItems()
    }

    /**
     * A crash or forced shutdown can leave decrypted preview bytes behind.
     * Remove only files created by this app's temporary preview routine.
     */
    private fun removeStalePlaintextPreviews() {
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("vault-preview-") &&
                (file.name.endsWith(".partial") || !file.name.endsWith(".bin"))
            ) {
                try { file.delete() } catch (_: Exception) { }
            }
        }
    }

    private fun refreshSavedItems() {
        val items = try {
            privateMediaStore.listItems()
        } catch (error: Exception) {
            statusText.text = "Could not read saved Vault list: ${error.message}"
            return
        }

        savedItemsLayout.removeAllViews()
        if (items.isEmpty()) {
            savedItemsLayout.addView(TextView(this).apply { text = "No saved Vault items yet." })
            return
        }

        items.forEachIndexed { index, item ->
            val details = TextView(this).apply {
                text = "${index + 1}. ${item.displayName}\n${item.mimeType} • ${DateFormat.getDateTimeInstance().format(Date(item.createdAt))}"
                textSize = 14f
                setPadding(8, 12, 8, 4)
            }
            val previewButton = Button(this).apply {
                text = "Verify and preview"
                setOnClickListener {
                    pendingPreviewItem = item
                    authenticateForPreview()
                }
            }
            savedItemsLayout.addView(details)
            savedItemsLayout.addView(previewButton)
        }
    }

    private fun authenticateForImport() {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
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
                        privateMediaStore.importEncrypted(uri, contentResolver, authorizedCipher)
                        statusText.text = "Encrypted copy and protected record saved. Original file was NOT deleted."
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

    private fun authenticateForPreview() {
        val item = pendingPreviewItem ?: return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            statusText.text = "Strong biometric authentication is unavailable. Preview cancelled."
            pendingPreviewItem = null
            return
        }

        val cipher = try {
            VaultKeyManager.createDecryptCipher(item.iv)
        } catch (error: Exception) {
            statusText.text = "Could not prepare secure preview: ${error.message}"
            pendingPreviewItem = null
            return
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Authenticate to decrypt and verify this file")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()

        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val selected = pendingPreviewItem
                    pendingPreviewItem = null
                    val authorizedCipher = result.cryptoObject?.cipher
                    if (selected == null || authorizedCipher == null) {
                        statusText.text = "Authentication completed, but preview was not opened."
                        return
                    }
                    try {
                        clearPreview()
                        val file = privateMediaStore.decryptAndVerifyToCache(
                            selected, cacheDir, authorizedCipher
                        )
                        previewFile = file
                        if (selected.mimeType.startsWith("image/")) {
                            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                                ?: error("The verified image could not be displayed")
                            previewBitmap = bitmap
                            previewImage.setImageBitmap(bitmap)
                            previewImage.visibility = View.VISIBLE
                            previewVideo.visibility = View.GONE
                        } else if (selected.mimeType.startsWith("video/")) {
                            previewImage.visibility = View.GONE
                            previewVideo.visibility = View.VISIBLE
                            previewVideo.setVideoPath(file.absolutePath)
                            previewVideo.setOnPreparedListener { it.start() }
                        } else {
                            error("This media type cannot be previewed")
                        }
                        statusText.text = "Integrity check passed. Temporary decrypted preview is open. Original remains in Gallery."
                    } catch (error: Exception) {
                        clearPreview()
                        statusText.text = "Preview failed or integrity check did not pass.\n${error.message}"
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    pendingPreviewItem = null
                    statusText.text = "Preview cancelled: $errString"
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun clearPreview() {
        try { previewVideo.stopPlayback() } catch (_: Exception) { }
        previewVideo.visibility = View.GONE
        previewImage.setImageDrawable(null)
        previewImage.visibility = View.GONE
        previewBitmap?.let { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        previewBitmap = null
        previewFile?.delete()
        previewFile = null
    }

    override fun onStop() {
        clearPreview()
        super.onStop()
    }
}

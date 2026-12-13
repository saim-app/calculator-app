package com.saimapp.calcsafevault

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.activity.result.IntentSenderRequest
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
    private var pendingHideItem: PrivateMediaStore.Item? = null
    private var pendingRestoreItem: PrivateMediaStore.Item? = null

    private val restoreMediaRequest = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val item = pendingRestoreItem
        pendingRestoreItem = null
        if (item == null) {
            statusText.text = "Gallery restore finished, but no Vault item was selected."
            return@registerForActivityResult
        }
        if (result.resultCode == RESULT_OK) {
            try {
                privateMediaStore.markSourceRestored(item)
                statusText.text = "Android restored the original media item. The encrypted Vault copy is also retained."
                refreshSavedItems()
            } catch (error: Exception) {
                statusText.text = "Android accepted the restore request, but Vault status could not be updated. Please check Gallery.\\n${error.message}"
            }
        } else {
            statusText.text = "You cancelled restore. The item remains in Android Trash; the encrypted Vault copy is safe."
        }
    }

    private val hideMediaRequest = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val item = pendingHideItem
        pendingHideItem = null
        if (item == null) {
            statusText.text = "Gallery request finished, but no Vault item was selected."
            return@registerForActivityResult
        }
        if (result.resultCode == RESULT_OK) {
            try {
                privateMediaStore.markSourceHidden(item)
                statusText.text = "Android moved the selected original to Trash. The encrypted Vault copy remains saved. Trash may be cleared automatically by Android."
                refreshSavedItems()
            } catch (error: Exception) {
                statusText.text = "Android accepted the request, but Vault status could not be updated. The encrypted copy remains saved. Please check Gallery Trash.\\n${error.message}"
            }
        } else {
            statusText.text = "You cancelled the Gallery change. The original remains where it was; the encrypted copy is still saved."
        }
    }

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            authenticateForImport()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // First launch must complete the new master-key setup before Vault access.
        val keyDatabase = VaultIndexDatabase(this)
        if (keyDatabase.readMasterKeyWrappers().isEmpty()) {
            startActivity(Intent(this, VaultSetupActivity::class.java))
            finish()
            return
        }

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
            if (file.name.startsWith("vault-preview-")) {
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
            if (item.integrityVerified && !item.sourceHidden && !item.sourceMediaUri.isNullOrBlank()) {
                val hideButton = Button(this).apply {
                    text = "Hide original from Gallery (Android Trash)"
                    setOnClickListener { authenticateForHide(item) }
                }
                savedItemsLayout.addView(hideButton)
            } else if (item.sourceHidden) {
                savedItemsLayout.addView(TextView(this).apply {
                    text = "Original moved to Android Trash. Encrypted Vault copy is retained."
                    setPadding(8, 4, 8, 8)
                })
                if (!item.sourceMediaUri.isNullOrBlank()) {
                    val restoreButton = Button(this).apply {
                        text = "Unhide / Restore original to Gallery"
                        setOnClickListener { authenticateForRestore(item) }
                    }
                    savedItemsLayout.addView(restoreButton)
                }
            } else if (item.sourceMediaUri.isNullOrBlank()) {
                savedItemsLayout.addView(TextView(this).apply {
                    text = "Gallery hide is unavailable for this provider/file."
                    setPadding(8, 4, 8, 8)
                })
            }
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
                        val mediaUri = try { MediaStore.getMediaUri(this@MainActivity, uri) } catch (_: Exception) { null }
                        privateMediaStore.importEncrypted(uri, mediaUri, contentResolver, VaultMediaCipherSession.legacy(authorizedCipher))
                        statusText.text = "Encrypted copy saved. Original file was NOT changed."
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
                            selected, cacheDir, VaultMediaCipherSession.legacy(authorizedCipher)
                        )
                        privateMediaStore.markIntegrityVerified(selected)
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
                        refreshSavedItems()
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

    /** Require fresh biometric authentication and a fresh integrity check before hiding. */
    private fun authenticateForHide(item: PrivateMediaStore.Item) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            statusText.text = "Strong biometric authentication is unavailable. Gallery item was not changed."
            return
        }
        val cipher = try {
            VaultKeyManager.createDecryptCipher(item.iv)
        } catch (error: Exception) {
            statusText.text = "Could not prepare encrypted-copy verification. Gallery item was not changed.\\n${error.message}"
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Verify the encrypted copy before moving the original to Trash")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authorizedCipher = result.cryptoObject?.cipher
                    if (authorizedCipher == null) {
                        statusText.text = "Verification could not start. Original was not changed."
                        return
                    }
                    var temp: File? = null
                    try {
                        temp = privateMediaStore.decryptAndVerifyToCache(item, cacheDir, VaultMediaCipherSession.legacy(authorizedCipher))
                        privateMediaStore.markIntegrityVerified(item)
                        check(temp.delete()) {
                            "Could not clear the temporary plaintext verification file. Original was not changed."
                        }
                        requestHideOriginal(item.copy(integrityVerified = true))
                    } catch (error: Exception) {
                        temp?.delete()
                        statusText.text = "Encrypted copy verification failed. Original was NOT changed.\\n${error.message}"
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    statusText.text = "Hide cancelled: $errString. Original was not changed."
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    /** Require fresh biometric authentication before asking Android to restore the item. */
    private fun authenticateForRestore(item: PrivateMediaStore.Item) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            statusText.text = "Strong biometric authentication is unavailable. Restore was not requested."
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Authenticate to restore the original Gallery item")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    requestRestoreOriginal(item)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    statusText.text = "Restore cancelled: $errString."
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo)
    }

    /**
     * Move the original into Android's reversible Trash only after the encrypted
     * copy has passed authenticated decryption and SHA-256 verification.
     */
    private fun requestHideOriginal(item: PrivateMediaStore.Item) {
        if (!item.integrityVerified) {
            statusText.text = "First verify the encrypted copy before hiding the original."
            return
        }
        val uri = item.sourceMediaUri?.let { Uri.parse(it) }
        if (uri == null || uri.authority != "media") {
            statusText.text = "This selected file is not a supported local Gallery media item."
            return
        }
        try {
            val request = MediaStore.createTrashRequest(contentResolver, listOf(uri), true)
            pendingHideItem = item
            hideMediaRequest.launch(IntentSenderRequest.Builder(request.intentSender).build())
            statusText.text = "Please review Android's system confirmation. Nothing changes unless you approve it."
        } catch (error: Exception) {
            pendingHideItem = null
            statusText.text = "Could not request Gallery permission. Original was not changed.\\n${error.message}"
        }
    }

    /** Restore the original MediaStore item from Android Trash with user approval. */
    private fun requestRestoreOriginal(item: PrivateMediaStore.Item) {
        if (!item.sourceHidden) {
            statusText.text = "This item is not marked as hidden."
            return
        }
        val uri = item.sourceMediaUri?.let { Uri.parse(it) }
        if (uri == null || uri.authority != "media") {
            statusText.text = "The original Gallery item cannot be restored from this Vault record."
            return
        }
        try {
            // value=false asks Android to remove the trashed state.
            val request = MediaStore.createTrashRequest(contentResolver, listOf(uri), false)
            pendingRestoreItem = item
            restoreMediaRequest.launch(IntentSenderRequest.Builder(request.intentSender).build())
            statusText.text = "Please approve Android's system restore confirmation."
        } catch (error: Exception) {
            pendingRestoreItem = null
            statusText.text = "Could not request Gallery restore. The encrypted Vault copy remains safe.\\n${error.message}"
        }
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

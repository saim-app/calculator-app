package com.saimapp.calcsafevault

import android.content.Intent
import android.app.AlertDialog
import android.app.Dialog
import android.text.InputType
import android.widget.EditText
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.GridLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import android.util.Log
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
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
    private lateinit var galleryLayout: GridLayout
    private val galleryThumbnails = linkedMapOf<String, Bitmap>()
    private lateinit var previewImage: ImageView
    private lateinit var previewVideo: VideoView
    private lateinit var videoPlayButton: Button
    private lateinit var privateMediaStore: PrivateMediaStore
    private var selectedUris: List<Uri> = emptyList()
    private var pendingPreviewItem: PrivateMediaStore.Item? = null
    private var previewFile: File? = null
    private var previewBitmap: Bitmap? = null
    private var previewPdfDescriptor: ParcelFileDescriptor? = null
    private var previewPdfRenderer: PdfRenderer? = null
    private var previewPdfPageIndex = 0
    private lateinit var pdfPreviousButton: Button
    private lateinit var pdfNextButton: Button
    private var fullScreenPhotoDialog: Dialog? = null
    private var pendingHideItem: PrivateMediaStore.Item? = null
    private var pendingRestoreItem: PrivateMediaStore.Item? = null
    private val unlockExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    // Prevent backgrounded gallery/preview workers from publishing stale UI results.
    private val foregroundWorkGuard = ForegroundWorkGuard()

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

    private val openFiles = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) {
            selectedUris = uris
            authenticateForImport()
        }
    }

    // Document picker is separate from the visual-media picker; selected bytes
    // are streamed directly into the same encrypted import pipeline.
    private val openDocuments = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            selectedUris = uris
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
        galleryLayout = GridLayout(this).apply {
            columnCount = 3
            useDefaultMargins = true
            setPadding(8, 8, 8, 8)
        }
        previewImage = ImageView(this).apply {
            adjustViewBounds = true
            visibility = View.GONE
            contentDescription = "Verified private image preview"
            setOnClickListener {
                previewBitmap?.let { bitmap -> showFullScreenPhoto(bitmap) }
            }
        }
        previewVideo = VideoView(this).apply {
            visibility = View.GONE
        }
        videoPlayButton = Button(this).apply {
            text = "PLAY VIDEO"
            visibility = View.GONE
            setOnClickListener {
                if (previewVideo.isPlaying) {
                    previewVideo.pause()
                    text = "RESUME VIDEO"
                } else {
                    previewVideo.start()
                    text = "PAUSE VIDEO"
                }
            }
        }

        val importButton = Button(this).apply {
            text = "Choose multiple photos or videos"
            setOnClickListener { openFiles.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
        }

        val importDocumentsButton = Button(this).apply {
            text = "Choose documents or PDF files"
            setOnClickListener {
                openDocuments.launch(arrayOf(
                    "application/pdf",
                    "text/plain",
                    "application/msword",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.ms-powerpoint",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                ))
            }
        }

        val galleryButton = Button(this).apply {
            text = "OPEN COMBINED PRIVATE GALLERY"
            textSize = 16f
            isAllCaps = true
            minHeight = 60
            setPadding(16, 12, 16, 12)
            contentDescription = "Open combined Private Gallery. Tap to view all saved photos together."
            setOnClickListener { authenticateForGallery() }
        }

        val galleryHeading = TextView(this).apply {
            text = "PRIVATE GALLERY — PHOTO GRID"
            textSize = 16f
            setPadding(8, 18, 8, 8)
        }
        val savedHeading = TextView(this).apply {
            text = "SAVED ITEMS — INDIVIDUAL PREVIEW"
            textSize = 16f
            setPadding(8, 18, 8, 8)
        }

        pdfPreviousButton = Button(this).apply {
            text = "Previous PDF page"
            isEnabled = false
            visibility = View.GONE
            setOnClickListener { renderPdfPage(previewPdfPageIndex - 1) }
        }
        pdfNextButton = Button(this).apply {
            text = "Next PDF page"
            isEnabled = false
            visibility = View.GONE
            setOnClickListener { renderPdfPage(previewPdfPageIndex + 1) }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
            addView(statusText)
            addView(galleryButton)
            addView(galleryHeading)
            addView(galleryLayout)
            addView(importButton)
            addView(importDocumentsButton)
            addView(savedHeading)
            addView(savedItemsLayout)
            addView(previewImage)
            addView(pdfPreviousButton)
            addView(pdfNextButton)
            addView(videoPlayButton)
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
        var failedDeletes = 0
        val removed = VaultPreviewCacheStartup.prepare(cacheDir) {
            failedDeletes++
        }
        if (failedDeletes > 0) {
            Log.w(
                "CalcSafeVault",
                "Could not remove $failedDeletes stale preview cache file(s); they will be retried on next startup."
            )
        }
        Log.d("CalcSafeVault", "Removed $removed stale preview cache file(s) at startup.")
    }

    /** Authenticate the Vault, then build verified thumbnails for both current and legacy encrypted images. */
    private fun authenticateForGallery() {
        val workToken = foregroundWorkGuard.capture()
        if (!foregroundWorkGuard.isCurrent(workToken)) return
        val items = privateMediaStore.listItems()
        if (items.isEmpty()) {
            statusText.text = "No saved Vault items yet."
            galleryLayout.removeAllViews()
            return
        }
        authenticateWithMasterKey(
            "Unlock to view all saved Vault items together",
            onAuthenticated = { masterKey ->
                if (!foregroundWorkGuard.isCurrent(workToken)) return@authenticateWithMasterKey
                val keyCopy = masterKey.clone()
                statusText.text = "Unlocking and verifying private gallery items..."
                unlockExecutor.execute {
                    val loaded = linkedMapOf<String, Bitmap>()
                    val failures = mutableListOf<String>()
                    try {
                        items.filter {
                            it.mediaFormatVersion == VaultMediaFormat.VMK_FORMAT_VERSION &&
                                it.mimeType.startsWith("image/")
                        }.forEach { item ->
                            if (!foregroundWorkGuard.isCurrent(workToken)) return@forEach
                            var temp: File? = null
                            try {
                                val cipher = VaultMediaCipherFactory.createDecryptCipher(
                                    keyCopy, item.iv, item.mediaFormatVersion
                                )
                                temp = privateMediaStore.decryptAndVerifyToCache(
                                    item, cacheDir, VaultMediaCipherSession.vmk(cipher)
                                )
                                privateMediaStore.markIntegrityVerified(item)
                                val bitmap = createGalleryThumbnail(temp)
                                if (foregroundWorkGuard.isCurrent(workToken)) loaded[item.id] = bitmap
                                else if (!bitmap.isRecycled) bitmap.recycle()
                            } catch (error: Exception) {
                                failures.add("${item.displayName}: ${error.message ?: "Verification failed"}")
                            } finally {
                                temp?.delete()
                            }
                        }
                    } finally {
                        keyCopy.fill(0)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !foregroundWorkGuard.isCurrent(workToken)) {
                            loaded.values.forEach { if (!it.isRecycled) it.recycle() }
                            return@runOnUiThread
                        }
                        val legacyImages = items.filter {
                            it.mediaFormatVersion == VaultMediaFormat.LEGACY_FORMAT_VERSION &&
                                it.mimeType.startsWith("image/")
                        }
                        authenticateLegacyGalleryThumbnails(
                            items, legacyImages, 0, loaded, failures, workToken
                        )
                    }
                }
            },
            onCancelled = { message ->
                if (!foregroundWorkGuard.isCurrent(workToken)) return@authenticateWithMasterKey
                statusText.text = "Private Gallery locked: $message"
            }
        )
    }

    /** Create a small thumbnail from an already authenticated, integrity-verified temporary file. */
    private fun createGalleryThumbnail(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: error("Thumbnail could not be created")
    }

    /**
     * Legacy format-0 files use a separate Android Keystore key. Each requires
     * its own biometric-authorized cipher; never try to decrypt them with the VMK.
     */
    private fun authenticateLegacyGalleryThumbnails(
        allItems: List<PrivateMediaStore.Item>,
        legacyImages: List<PrivateMediaStore.Item>,
        index: Int,
        loaded: LinkedHashMap<String, Bitmap>,
        failures: MutableList<String>,
        workToken: Long
    ) {
        if (!foregroundWorkGuard.isCurrent(workToken) || isFinishing || isDestroyed) {
            loaded.values.forEach { if (!it.isRecycled) it.recycle() }
            return
        }
        if (index >= legacyImages.size) {
            finishPrivateGallery(allItems, loaded, failures, workToken)
            return
        }
        val item = legacyImages[index]
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            failures.add("${item.displayName}: strong fingerprint authentication is unavailable")
            finishPrivateGallery(allItems, loaded, failures, workToken)
            return
        }
        val cipher = try {
            VaultKeyManager.createDecryptCipher(item.iv)
        } catch (error: Exception) {
            failures.add("${item.displayName}: ${error.message ?: "Could not prepare decryption"}")
            authenticateLegacyGalleryThumbnails(allItems, legacyImages, index + 1, loaded, failures, workToken)
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle("Fingerprint required to add this older photo to Private Gallery")
            .setNegativeButtonText("Stop")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!foregroundWorkGuard.isCurrent(workToken)) {
                        loaded.values.forEach { if (!it.isRecycled) it.recycle() }
                        return
                    }
                    val authorizedCipher = result.cryptoObject?.cipher
                    if (authorizedCipher == null) {
                        failures.add("${item.displayName}: biometric authentication did not provide a secure cipher")
                        authenticateLegacyGalleryThumbnails(allItems, legacyImages, index + 1, loaded, failures, workToken)
                        return
                    }
                    unlockExecutor.execute {
                        var temp: File? = null
                        try {
                            temp = privateMediaStore.decryptAndVerifyToCache(
                                item, cacheDir, VaultMediaCipherSession.legacy(authorizedCipher)
                            )
                            privateMediaStore.markIntegrityVerified(item)
                            val bitmap = createGalleryThumbnail(temp)
                            runOnUiThread {
                                if (isFinishing || isDestroyed || !foregroundWorkGuard.isCurrent(workToken)) {
                                    if (!bitmap.isRecycled) bitmap.recycle()
                                    loaded.values.forEach { if (!it.isRecycled) it.recycle() }
                                    return@runOnUiThread
                                }
                                loaded[item.id] = bitmap
                                authenticateLegacyGalleryThumbnails(
                                    allItems, legacyImages, index + 1, loaded, failures, workToken
                                )
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                if (!foregroundWorkGuard.isCurrent(workToken)) {
                                    loaded.values.forEach { if (!it.isRecycled) it.recycle() }
                                    return@runOnUiThread
                                }
                                failures.add("${item.displayName}: ${error.message ?: "Verification failed"}")
                                authenticateLegacyGalleryThumbnails(
                                    allItems, legacyImages, index + 1, loaded, failures, workToken
                                )
                            }
                        } finally {
                            temp?.delete()
                        }
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!foregroundWorkGuard.isCurrent(workToken)) {
                        loaded.values.forEach { if (!it.isRecycled) it.recycle() }
                        return
                    }
                    failures.add("${item.displayName}: fingerprint step stopped ($errString)")
                    finishPrivateGallery(allItems, loaded, failures, workToken)
                }

                override fun onAuthenticationFailed() {
                    if (!foregroundWorkGuard.isCurrent(workToken)) return
                    statusText.text = "Fingerprint not recognized. Try again for this older photo."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun finishPrivateGallery(
        items: List<PrivateMediaStore.Item>,
        loaded: LinkedHashMap<String, Bitmap>,
        failures: List<String>,
        workToken: Long
    ) {
        if (isFinishing || isDestroyed || !foregroundWorkGuard.isCurrent(workToken)) {
            loaded.values.forEach { if (!it.isRecycled) it.recycle() }
            return
        }
        galleryThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
        galleryThumbnails.clear()
        galleryThumbnails.putAll(loaded)
        renderPrivateGallery(items, failures)
        statusText.text = "Private Gallery opened. Verified image thumbnails are held in memory only. " +
            if (failures.isEmpty()) "" else "${failures.size} item(s) could not be shown."
    }

    private fun renderPrivateGallery(items: List<PrivateMediaStore.Item>, failures: List<String>) {
        galleryLayout.removeAllViews()
        items.forEach { item ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(4, 4, 4, 8)
            }
            val size = (104 * resources.displayMetrics.density).toInt()
            val thumbnail = galleryThumbnails[item.id]
            if (thumbnail != null) {
                val image = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(thumbnail)
                    contentDescription = "Open ${item.displayName} full screen"
                    setOnClickListener {
                        pendingPreviewItem = item
                        authenticateForPreview()
                    }
                }
                tile.addView(image)
            } else {
                val placeholder = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    gravity = android.view.Gravity.CENTER
                    text = if (item.mimeType.startsWith("video/")) "VIDEO" else "FILE"
                    textSize = 16f
                    setBackgroundColor(Color.LTGRAY)
                    setOnClickListener {
                        pendingPreviewItem = item
                        authenticateForPreview()
                    }
                }
                tile.addView(placeholder)
            }
            tile.addView(TextView(this).apply {
                text = item.displayName
                textSize = 11f
                maxLines = 2
                gravity = android.view.Gravity.CENTER
            })
            galleryLayout.addView(tile)
        }
        if (items.isEmpty()) {
            galleryLayout.addView(TextView(this).apply { text = "No saved Vault items." })
        }
    }

    private fun clearGalleryThumbnails() {
        galleryThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
        galleryThumbnails.clear()
        if (::galleryLayout.isInitialized) galleryLayout.removeAllViews()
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

    /**
     * Unlock the configured Vault master key through its biometric wrapper.
     * The returned key exists only for the duration of the callback.
     */
    /**
     * Offer the configured PIN or strong biometric to unwrap the same Vault
     * master key used by the encrypted-media path. PIN derivation runs off the UI thread.
     */
    private fun authenticateWithMasterKey(
        subtitle: String,
        onAuthenticated: (ByteArray) -> Unit,
        onCancelled: (String) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle("Unlock CalcSafe Vault")
            .setItems(arrayOf("Use 6-digit PIN", "Use pattern", "Use fingerprint", "Use recovery code", "Reset PIN using recovery code")) { _, which ->
                when (which) {
                    0 -> authenticateMasterKeyWithPin(subtitle, onAuthenticated, onCancelled)
                    1 -> authenticateMasterKeyWithPattern(subtitle, onAuthenticated, onCancelled)
                    2 -> authenticateMasterKeyWithBiometric(subtitle, onAuthenticated, onCancelled)
                    3 -> authenticateMasterKeyWithRecoveryCode(subtitle, onAuthenticated, onCancelled)
                    else -> resetPinWithRecoveryCode(onCancelled)
                }
            }
            .setOnCancelListener { onCancelled("Unlock cancelled.") }
            .show()
    }

    private fun authenticateMasterKeyWithPin(
        subtitle: String,
        onAuthenticated: (ByteArray) -> Unit,
        onCancelled: (String) -> Unit
    ) {
        val pinInput = EditText(this).apply {
            hint = "Enter your 6-digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Vault PIN")
            .setMessage(subtitle)
            .setView(pinInput)
            .setNegativeButton("Cancel") { _, _ -> onCancelled("PIN unlock cancelled.") }
            .setPositiveButton("Unlock", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = VaultSetupInputValidator.normalizePin(pinInput.text.toString()).toCharArray()
                if (pin.size != 6 || pin.any { it !in '0'..'9' }) {
                    pin.fill('\u0000')
                    pinInput.error = "Enter exactly 6 digits."
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                pinInput.isEnabled = false
                statusText.text = "Checking PIN securely. Please wait..."
                unlockExecutor.execute {
                    var masterKey: ByteArray? = null
                    var failure: Exception? = null
                    try {
                        masterKey = VaultKeyUnlocker(VaultIndexDatabase(this)).unlockWithPin(pin)
                    } catch (error: Exception) {
                        failure = error
                    } finally {
                        pin.fill('\u0000')
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) {
                            masterKey?.fill(0)
                            return@runOnUiThread
                        }
                        if (masterKey != null) {
                            dialog.dismiss()
                            try {
                                onAuthenticated(masterKey)
                            } finally {
                                masterKey.fill(0)
                            }
                        } else {
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            pinInput.isEnabled = true
                            pinInput.text.clear()
                            statusText.text = "PIN was not accepted. Please try again. ${failure?.message ?: ""}"
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun authenticateMasterKeyWithPattern(
        subtitle: String,
        onAuthenticated: (ByteArray) -> Unit,
        onCancelled: (String) -> Unit
    ) {
        val selectedPoints = StringBuilder()
        val selectionText = TextView(this).apply {
            text = "Tap 4–9 different points in the same order used during setup."
            textSize = 15f
            setPadding(8, 12, 8, 16)
        }
        val grid = GridLayout(this).apply {
            columnCount = 3
            rowCount = 3
            useDefaultMargins = true
        }
        val pointButtons = (1..9).map { point ->
            Button(this).apply {
                text = point.toString()
                textSize = 20f
                setOnClickListener {
                    if (selectedPoints.contains(point.toString())) {
                        selectionText.text = "Each point can be selected only once. Clear to start again."
                    } else if (selectedPoints.length >= 9) {
                        selectionText.text = "All 9 points are selected."
                    } else {
                        selectedPoints.append(point)
                        selectionText.text = "Selected points: " + "• ".repeat(selectedPoints.length)
                    }
                }
            }
        }
        pointButtons.forEach { pointButton ->
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            }
            pointButton.layoutParams = params
            grid.addView(pointButton)
        }
        val clearButton = Button(this).apply {
            text = "Clear pattern"
            setOnClickListener {
                selectedPoints.clear()
                selectionText.text = "Pattern cleared. Tap 4–9 different points."
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 8)
            addView(selectionText)
            addView(grid)
            addView(clearButton)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Vault pattern")
            .setMessage(subtitle)
            .setView(content)
            .setNegativeButton("Cancel") { _, _ -> onCancelled("Pattern unlock cancelled.") }
            .setPositiveButton("Unlock", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val patternValue = selectedPoints.toString()
                try {
                    VaultSetupInputValidator.validatePattern(patternValue, patternValue)
                } catch (error: IllegalArgumentException) {
                    selectionText.text = error.message ?: "Enter a valid pattern."
                    return@setOnClickListener
                }

                val pattern = patternValue.toCharArray()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                pointButtons.forEach { it.isEnabled = false }
                clearButton.isEnabled = false
                statusText.text = "Checking pattern securely. Please wait..."
                unlockExecutor.execute {
                    var masterKey: ByteArray? = null
                    var failure: Exception? = null
                    try {
                        masterKey = VaultKeyUnlocker(VaultIndexDatabase(this)).unlockWithPattern(pattern)
                    } catch (error: Exception) {
                        failure = error
                    } finally {
                        pattern.fill('\u0000')
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) {
                            masterKey?.fill(0)
                            return@runOnUiThread
                        }
                        if (masterKey != null) {
                            dialog.dismiss()
                            try {
                                onAuthenticated(masterKey)
                            } finally {
                                masterKey.fill(0)
                            }
                        } else {
                            selectedPoints.clear()
                            selectionText.text = "Pattern was not accepted. Please try again."
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            pointButtons.forEach { it.isEnabled = true }
                            clearButton.isEnabled = true
                            statusText.text = "Pattern was not accepted. Please try again. ${failure?.message ?: ""}"
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun authenticateMasterKeyWithRecoveryCode(
        subtitle: String,
        onAuthenticated: (ByteArray) -> Unit,
        onCancelled: (String) -> Unit
    ) {
        val recoveryInput = EditText(this).apply {
            hint = "Enter your saved recovery code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Vault recovery")
            .setMessage("$subtitle\\n\\nEnter the recovery code you saved during setup. Anyone with this code can unlock your Vault. Do not share it.")
            .setView(recoveryInput)
            .setNegativeButton("Cancel") { _, _ -> onCancelled("Recovery cancelled.") }
            .setPositiveButton("Recover and unlock", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val recoveryCode = recoveryInput.text.toString().trim()
                if (recoveryCode.isBlank()) {
                    recoveryInput.error = "Enter your saved recovery code."
                    return@setOnClickListener
                }

                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                recoveryInput.isEnabled = false
                statusText.text = "Checking recovery code securely. Please wait..."
                unlockExecutor.execute {
                    var masterKey: ByteArray? = null
                    var failure: Exception? = null
                    try {
                        masterKey = VaultKeyUnlocker(VaultIndexDatabase(this))
                            .unlockWithRecoveryCode(recoveryCode)
                    } catch (error: Exception) {
                        failure = error
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) {
                            masterKey?.fill(0)
                            return@runOnUiThread
                        }
                        if (masterKey != null) {
                            dialog.dismiss()
                            try {
                                onAuthenticated(masterKey)
                            } finally {
                                masterKey.fill(0)
                            }
                        } else {
                            recoveryInput.isEnabled = true
                            recoveryInput.text.clear()
                            recoveryInput.error = "Recovery code was not accepted. Check it and try again."
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            statusText.text = "Recovery failed. Your Vault data was not changed. ${failure?.message ?: ""}"
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun resetPinWithRecoveryCode(onCancelled: (String) -> Unit) {
        val recoveryInput = EditText(this).apply {
            hint = "Enter your saved recovery code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine(true)
        }
        val newPinInput = EditText(this).apply {
            hint = "Create new 6-digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirmPinInput = EditText(this).apply {
            hint = "Confirm new 6-digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 8)
            addView(recoveryInput)
            addView(newPinInput)
            addView(confirmPinInput)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Reset Vault PIN")
            .setMessage("Verify with your saved recovery code, then create a new PIN. Your pattern, fingerprint, recovery code, and encrypted files will remain unchanged.")
            .setView(fields)
            .setNegativeButton("Cancel") { _, _ -> onCancelled("PIN reset cancelled.") }
            .setPositiveButton("Reset PIN", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val recoveryCode = recoveryInput.text.toString().trim()
                val pinText = VaultSetupInputValidator.normalizePin(newPinInput.text.toString())
                val confirmText = VaultSetupInputValidator.normalizePin(confirmPinInput.text.toString())
                try {
                    VaultSetupInputValidator.validatePin(pinText, confirmText)
                } catch (error: IllegalArgumentException) {
                    confirmPinInput.error = error.message ?: "Enter matching 6-digit PINs."
                    return@setOnClickListener
                }
                if (recoveryCode.isBlank()) {
                    recoveryInput.error = "Enter your saved recovery code."
                    return@setOnClickListener
                }

                val newPin = pinText.toCharArray()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                recoveryInput.isEnabled = false
                newPinInput.isEnabled = false
                confirmPinInput.isEnabled = false
                statusText.text = "Verifying recovery code and securely updating PIN. Please wait..."
                unlockExecutor.execute {
                    var failure: Exception? = null
                    try {
                        VaultKeyUnlocker(VaultIndexDatabase(this))
                            .resetPinWithRecoveryCode(recoveryCode, newPin)
                    } catch (error: Exception) {
                        failure = error
                    } finally {
                        newPin.fill('\u0000')
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (failure == null) {
                            dialog.dismiss()
                            statusText.text = "PIN reset successfully. Use your new 6-digit PIN next time. Pattern, fingerprint, recovery code, and saved files were not changed."
                        } else {
                            recoveryInput.isEnabled = true
                            newPinInput.isEnabled = true
                            confirmPinInput.isEnabled = true
                            recoveryInput.text.clear()
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            statusText.text = "PIN was not changed. Check your recovery code and try again. ${failure.message ?: ""}"
                        }
                    }
                }
            }
        }
        dialog.show()
    }
    private fun authenticateMasterKeyWithBiometric(
        subtitle: String,
        onAuthenticated: (ByteArray) -> Unit,
        onCancelled: (String) -> Unit
    ) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            onCancelled("Strong biometric authentication is unavailable.")
            return
        }
        val unlocker = VaultKeyUnlocker(VaultIndexDatabase(this))
        val cipher = try {
            unlocker.createBiometricUnwrapCipher()
        } catch (error: Exception) {
            onCancelled("Could not prepare Vault master-key unlock: ${error.message}")
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("CalcSafe Vault")
            .setSubtitle(subtitle)
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authenticatedCipher = result.cryptoObject?.cipher
                    if (authenticatedCipher == null) {
                        onCancelled("Biometric authentication completed without a secure key.")
                        return
                    }
                    var masterKey: ByteArray? = null
                    try {
                        masterKey = unlocker.unlockWithBiometric(authenticatedCipher)
                        onAuthenticated(masterKey)
                    } catch (error: Exception) {
                        onCancelled("Vault master-key unlock failed: ${error.message}")
                    } finally {
                        masterKey?.fill(0)
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onCancelled("Authentication cancelled: $errString")
                }

                override fun onAuthenticationFailed() {
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun authenticateForImport() {
        val uris = selectedUris.toList()
        if (uris.isEmpty()) return
        authenticateWithMasterKey(
            "Authenticate once to encrypt ${uris.size} selected file(s)",
            onAuthenticated = { masterKey ->
                selectedUris = emptyList()
                // The authentication callback clears its key as soon as it returns.
                // Keep a private worker copy and clear it after all selected files finish.
                val keyCopy = masterKey.clone()
                statusText.text = "Encrypting ${uris.size} selected file(s). Please keep CalcSafe open."
                try {
                    unlockExecutor.execute {
                        var savedCount = 0
                        val failures = mutableListOf<String>()
                        try {
                            uris.forEach { uri ->
                                try {
                                    val mediaUri = try {
                                        MediaStore.getMediaUri(this, uri)
                                    } catch (_: Exception) {
                                        null
                                    }
                                    val session = VaultMediaCipherFactory.createEncryptSession(keyCopy)
                                    privateMediaStore.importEncrypted(
                                        uri,
                                        mediaUri,
                                        contentResolver,
                                        VaultMediaCipherSession.vmk(session.cipher)
                                    )
                                    savedCount++
                                } catch (error: Exception) {
                                    failures.add(
                                        "${uri.lastPathSegment ?: "Selected file"}: ${error.message ?: "Import failed"}"
                                    )
                                }
                            }
                        } finally {
                            keyCopy.fill(0)
                        }
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            statusText.text = if (failures.isEmpty()) {
                                "$savedCount file(s) encrypted and saved. Original files were NOT changed."
                            } else {
                                "$savedCount file(s) saved. ${failures.size} file(s) failed:\\n${failures.joinToString("\\n")}"
                            }
                            refreshSavedItems()
                        }
                    }
                } catch (error: RuntimeException) {
                    keyCopy.fill(0)
                    statusText.text = "Import could not start. No selected file was changed. ${error.message ?: ""}"
                }
            },
            onCancelled = { message ->
                selectedUris = emptyList()
                statusText.text = "Import cancelled: $message"
            }
        )
    }

    private fun showVerifiedPreview(selected: PrivateMediaStore.Item, session: VaultMediaCipherSession) {
        try {
            clearPreview()
            val file = privateMediaStore.decryptAndVerifyToCache(selected, cacheDir, session)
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
                videoPlayButton.visibility = View.VISIBLE
                videoPlayButton.text = "PLAY VIDEO"
                val controls = MediaController(this)
                controls.setAnchorView(previewVideo)
                previewVideo.setMediaController(controls)
                previewVideo.setOnPreparedListener { player ->
                    player.isLooping = false
                    previewVideo.start()
                }
                previewVideo.setOnCompletionListener {
                    statusText.text = "Video finished. The encrypted Vault copy remains safe."
                }
                previewVideo.setOnErrorListener { _, what, extra ->
                    statusText.text = "Video could not play (decoder error $what/$extra). The encrypted Vault copy remains safe."
                    true
                }
                previewVideo.setVideoPath(file.absolutePath)
            } else if (selected.mimeType == "application/pdf" ||
                selected.displayName.endsWith(".pdf", ignoreCase = true)
            ) {
                previewVideo.visibility = View.GONE
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                previewPdfDescriptor = descriptor
                val renderer = PdfRenderer(descriptor)
                previewPdfRenderer = renderer
                check(renderer.pageCount > 0) { "This PDF has no pages" }
                previewPdfPageIndex = 0
                pdfPreviousButton.visibility = View.VISIBLE
                pdfNextButton.visibility = View.VISIBLE
                renderPdfPage(0)
            } else {
                error("This media type cannot be previewed")
            }
            if (previewPdfRenderer == null) {
                statusText.text = "Integrity check passed. Temporary decrypted preview is open. Original remains in Gallery."
            }
            refreshSavedItems()
        } catch (error: Exception) {
            clearPreview()
            statusText.text = "Preview failed or integrity check did not pass.\\n${error.message}"
        }
    }


    /** Render one verified PDF page with a bounded bitmap and deterministic cleanup. */
    private fun renderPdfPage(pageIndex: Int) {
        val renderer = previewPdfRenderer ?: return
        if (pageIndex !in 0 until renderer.pageCount) return

        var renderedBitmap: Bitmap? = null
        var installed = false
        try {
            renderer.openPage(pageIndex).use { page ->
                val longestSide = maxOf(page.width, page.height)
                check(longestSide > 0) { "This PDF page has invalid dimensions" }
                // Bound each rendered page to at most 2048 pixels on its longest side.
                // This keeps the ARGB_8888 allocation near or below 16 MiB.
                val scale = minOf(1f, 2048f / longestSide.toFloat())
                val width = (page.width * scale).toInt().coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                renderedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                page.render(
                    renderedBitmap!!,
                    null,
                    null,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
            }

            val nextBitmap = renderedBitmap ?: error("PDF page bitmap was not created")
            val previousBitmap = previewBitmap
            previewImage.setImageBitmap(nextBitmap)
            previewBitmap = nextBitmap
            installed = true
            if (previousBitmap != null && previousBitmap !== nextBitmap && !previousBitmap.isRecycled) {
                previousBitmap.recycle()
            }

            previewImage.visibility = View.VISIBLE
            previewPdfPageIndex = pageIndex
            pdfPreviousButton.isEnabled = pageIndex > 0
            pdfNextButton.isEnabled = pageIndex < renderer.pageCount - 1
            statusText.text = "PDF page ${pageIndex + 1} of ${renderer.pageCount}. Encrypted Vault copy remains safe."
        } catch (error: OutOfMemoryError) {
            statusText.text = "Not enough memory to display this PDF page. The encrypted Vault copy remains safe."
        } catch (error: Exception) {
            statusText.text = "Could not display this PDF page: ${error.message ?: "unknown error"}"
        } finally {
            if (!installed) {
                renderedBitmap?.let { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    private fun authenticateForPreview() {
        val workToken = foregroundWorkGuard.capture()
        if (!foregroundWorkGuard.isCurrent(workToken)) return
        val item = pendingPreviewItem ?: return
        if (item.mediaFormatVersion == VaultMediaFormat.VMK_FORMAT_VERSION) {
            authenticateWithMasterKey(
                "Authenticate to decrypt and verify this file",
                onAuthenticated = { masterKey ->
                    if (!foregroundWorkGuard.isCurrent(workToken)) return@authenticateWithMasterKey
                    pendingPreviewItem = null
                    try {
                        val cipher = VaultMediaCipherFactory.createDecryptCipher(
                            masterKey, item.iv, item.mediaFormatVersion
                        )
                        showVerifiedPreview(item, VaultMediaCipherSession.vmk(cipher))
                    } catch (error: Exception) {
                        clearPreview()
                        statusText.text = "Preview failed.\\n${error.message}"
                    }
                },
                onCancelled = { message ->
                    if (!foregroundWorkGuard.isCurrent(workToken)) return@authenticateWithMasterKey
                    pendingPreviewItem = null
                    statusText.text = "Preview cancelled: $message"
                }
            )
            return
        }

        // Existing format-0 items remain readable during the staged migration.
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
            .setSubtitle("Authenticate to decrypt and verify this older Vault file")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!foregroundWorkGuard.isCurrent(workToken)) return
                    pendingPreviewItem = null
                    val authorizedCipher = result.cryptoObject?.cipher
                    if (authorizedCipher == null) {
                        statusText.text = "Authentication completed, but preview was not opened."
                        return
                    }
                    showVerifiedPreview(item, VaultMediaCipherSession.legacy(authorizedCipher))
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!foregroundWorkGuard.isCurrent(workToken)) return
                    pendingPreviewItem = null
                    statusText.text = "Preview cancelled: $errString"
                }
                override fun onAuthenticationFailed() {
                    if (!foregroundWorkGuard.isCurrent(workToken)) return
                    statusText.text = "Biometric not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    /** Verify with the same key family used to encrypt the media before hiding its original. */
    private fun authenticateForHide(item: PrivateMediaStore.Item) {
        val verifyAndHide: (VaultMediaCipherSession) -> Unit = { session ->
            var temp: File? = null
            try {
                temp = privateMediaStore.decryptAndVerifyToCache(item, cacheDir, session)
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

        if (item.mediaFormatVersion == VaultMediaFormat.VMK_FORMAT_VERSION) {
            authenticateWithMasterKey(
                "Verify the encrypted copy before moving the original to Trash",
                onAuthenticated = { masterKey ->
                    try {
                        val cipher = VaultMediaCipherFactory.createDecryptCipher(
                            masterKey, item.iv, item.mediaFormatVersion
                        )
                        verifyAndHide(VaultMediaCipherSession.vmk(cipher))
                    } catch (error: Exception) {
                        statusText.text = "Verification failed. Original was not changed.\\n${error.message}"
                    }
                },
                onCancelled = { message ->
                    statusText.text = "Hide cancelled: $message. Original was not changed."
                }
            )
            return
        }

        // Keep support for existing format-0 media until migration is implemented.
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
                    verifyAndHide(VaultMediaCipherSession.legacy(authorizedCipher))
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

    /**
     * Open the already-authenticated, verified in-memory image in a full-screen viewer.
     * The encrypted source remains untouched; the temporary bitmap is cleared with preview.
     */
    private fun showFullScreenPhoto(bitmap: Bitmap) {
        fullScreenPhotoDialog?.dismiss()

        val image = ImageView(this).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            adjustViewBounds = false
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            contentDescription = "Full-screen private photo. Tap to close."
            setOnClickListener { fullScreenPhotoDialog?.dismiss() }
        }

        // Use a fullscreen window theme so the viewer is not constrained by
        // the app's normal dialog width or height on different Android devices.
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        fullScreenPhotoDialog = dialog
        dialog.setContentView(image)
        dialog.setOnDismissListener {
            image.setImageDrawable(null)
            if (fullScreenPhotoDialog === dialog) {
                fullScreenPhotoDialog = null
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }
    }

    private fun clearPreview() {
        fullScreenPhotoDialog?.dismiss()
        fullScreenPhotoDialog = null

        if (::previewVideo.isInitialized) {
            try { previewVideo.stopPlayback() } catch (_: Exception) { }
            previewVideo.visibility = View.GONE
        }
        if (::videoPlayButton.isInitialized) {
            videoPlayButton.visibility = View.GONE
        }
        if (::previewImage.isInitialized) {
            previewImage.setImageDrawable(null)
            previewImage.visibility = View.GONE
        }

        previewBitmap?.let { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        previewBitmap = null

        try { previewPdfRenderer?.close() } catch (_: Exception) { }
        previewPdfRenderer = null
        previewPdfPageIndex = 0

        if (::pdfPreviousButton.isInitialized) {
            pdfPreviousButton.visibility = View.GONE
            pdfPreviousButton.isEnabled = false
        }
        if (::pdfNextButton.isInitialized) {
            pdfNextButton.visibility = View.GONE
            pdfNextButton.isEnabled = false
        }

        try { previewPdfDescriptor?.close() } catch (_: Exception) { }
        previewPdfDescriptor = null

        previewFile?.delete()
        previewFile = null
    }

    override fun onStart() {
        super.onStart()
        foregroundWorkGuard.onStart()
    }

    override fun onStop() {
        foregroundWorkGuard.onStop()
        clearPreview()
        clearGalleryThumbnails()
        super.onStop()
    }
}
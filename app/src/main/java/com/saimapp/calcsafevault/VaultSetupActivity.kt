package com.saimapp.calcsafevault

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher
import java.util.concurrent.Executors

/**
 * First-run setup only. No media import or legacy media-key operation is exposed here.
 * The master-key wrappers are committed only after the recovery code is confirmed.
 */
class VaultSetupActivity : FragmentActivity() {
    private lateinit var database: VaultIndexDatabase
    private lateinit var status: TextView
    private lateinit var pin: EditText
    private lateinit var pinConfirm: EditText
    private lateinit var pinMatchStatus: TextView
    private lateinit var patternLabel: TextView
    private lateinit var patternConfirmLabel: TextView
    private lateinit var recoveryConfirm: EditText
    private val firstPattern = StringBuilder()
    private val secondPattern = StringBuilder()
    private var collectingConfirmation = false
    private var pendingSetup: VaultKeySetup.PendingSetup? = null
    private var isSavingRecovery = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        database = VaultIndexDatabase(this)

        if (database.readMasterKeyWrappers().isNotEmpty()) {
            openMainScreen()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
        }
        val heading = TextView(this).apply {
            text = "Set up your CalcSafe Vault"
            textSize = 23f
        }
        val intro = TextView(this).apply {
            text = "Create a six-digit PIN, a pattern, and a recovery code. Your files are not imported or changed during setup."
            textSize = 15f
            setPadding(0, 12, 0, 20)
        }
        pin = EditText(this).apply {
            hint = "Create 6-digit PIN"
            inputType = 2
        }
        pinConfirm = EditText(this).apply {
            hint = "Confirm 6-digit PIN"
            inputType = 2
        }
        pinMatchStatus = TextView(this).apply {
            text = "Enter the same six digits in both PIN boxes."
            textSize = 13f
        }
        val pinWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updatePinMatchStatus()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        pin.addTextChangedListener(pinWatcher)
        pinConfirm.addTextChangedListener(pinWatcher)
        patternLabel = TextView(this).apply {
            text = "Create pattern: tap 4–9 different points in order"
            setPadding(0, 18, 0, 6)
        }
        val firstGrid = createPatternGrid(false)
        patternConfirmLabel = TextView(this).apply {
            text = "Confirm pattern: tap the same points in the same order"
            setPadding(0, 18, 0, 6)
        }
        val secondGrid = createPatternGrid(true)
        val clearButton = Button(this).apply {
            text = "Clear pattern entries"
            setOnClickListener {
                firstPattern.clear()
                secondPattern.clear()
                collectingConfirmation = false
                updatePatternLabels()
            }
        }
        val prepareButton = Button(this).apply {
            text = "Continue to fingerprint confirmation"
            setOnClickListener { validateAndAuthenticate() }
        }
        recoveryConfirm = EditText(this).apply {
            hint = "Re-enter recovery code shown below"
            visibility = View.GONE
        }
        val confirmRecovery = Button(this).apply {
            text = "Confirm recovery code and finish setup"
            visibility = View.GONE
            setOnClickListener { confirmAndSave() }
        }
        recoveryConfirm.tag = confirmRecovery

        status = TextView(this).apply {
            text = "Step 1 of 2: choose and confirm your credentials."
            textSize = 14f
            setPadding(0, 18, 0, 10)
        }
        root.addView(heading)
        root.addView(intro)
        root.addView(TextView(this).apply { text = "PIN" })
        root.addView(pin)
        root.addView(pinConfirm)
        root.addView(pinMatchStatus)
        root.addView(patternLabel)
        root.addView(firstGrid)
        root.addView(patternConfirmLabel)
        root.addView(secondGrid)
        root.addView(clearButton)
        root.addView(prepareButton)
        root.addView(recoveryConfirm)
        root.addView(confirmRecovery)
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun updatePinMatchStatus() {
        val first = VaultSetupInputValidator.normalizePin(pin.text.toString())
        val second = VaultSetupInputValidator.normalizePin(pinConfirm.text.toString())
        pinMatchStatus.text = when {
            first.length < 6 || second.length < 6 -> "Enter six digits in both PIN boxes."
            first == second -> "PINs match."
            else -> "PINs do not match. Check both boxes."
        }
    }

    private fun createPatternGrid(isConfirmation: Boolean): GridLayout {
        return GridLayout(this).apply {
            columnCount = 3
            rowCount = 3
            for (point in 1..9) {
                addView(Button(this@VaultSetupActivity).apply {
                    text = point.toString()
                    setOnClickListener {
                        val target = if (isConfirmation) secondPattern else firstPattern
                        if (target.contains(point.toString())) {
                            status.text = "Each pattern point can be selected only once. Clear and try again."
                        } else if (target.length < 9) {
                            target.append(point)
                            updatePatternLabels()
                        }
                    }
                }, GridLayout.LayoutParams().apply {
                    width = 0
                    height = 58
                    columnSpec = GridLayout.spec((point - 1) % 3, 1f)
                    rowSpec = GridLayout.spec((point - 1) / 3)
                    setMargins(4, 4, 4, 4)
                })
            }
        }
    }

    private fun updatePatternLabels() {
        patternLabel.text = "Create pattern: ${if (firstPattern.isEmpty()) "not entered" else firstPattern.map { '•' }.joinToString(" ")}"
        patternConfirmLabel.text = "Confirm pattern: ${if (secondPattern.isEmpty()) "not entered" else secondPattern.map { '•' }.joinToString(" ")}"
    }

    private fun validateAndAuthenticate() {
        try {
            VaultSetupInputValidator.validatePin(pin.text.toString(), pinConfirm.text.toString())
            VaultSetupInputValidator.validatePattern(firstPattern.toString(), secondPattern.toString())
        } catch (error: IllegalArgumentException) {
            status.text = error.message ?: "Please check your PIN and pattern."
            return
        }

        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            status.text = "A strong fingerprint/biometric is not enrolled or available. Setup cannot continue; no keys were saved."
            return
        }

        val cipher = try {
            VaultBiometricKeyManager.createWrapCipher()
        } catch (error: Exception) {
            status.text = "Could not prepare fingerprint key: ${error.message}"
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Protect your Vault master key")
            .setSubtitle("Confirm your fingerprint to create the biometric recovery method")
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
                        status.text = "Fingerprint was accepted but the secure key operation did not return. Nothing was saved."
                        return
                    }
                    prepareRecoveryStep(authenticatedCipher)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    status.text = "Fingerprint confirmation cancelled: $errString. Nothing was saved."
                }

                override fun onAuthenticationFailed() {
                    status.text = "Fingerprint not recognized. Try again."
                }
            }
        )
        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private val setupExecutor = Executors.newSingleThreadExecutor()

    private fun prepareRecoveryStep(authenticatedCipher: Cipher) {
        status.text = "Preparing your secure recovery code. Please wait..."
        val normalizedPin = VaultSetupInputValidator.normalizePin(pin.text.toString()).toCharArray()
        val pattern = firstPattern.toString().toCharArray()

        setupExecutor.execute {
            try {
                val setup = VaultKeySetup.prepareInitialWrappers(
                    normalizedPin,
                    pattern,
                    authenticatedCipher,
                    database
                )
                runOnUiThread {
                    pendingSetup = setup
                    recoveryConfirm.visibility = View.VISIBLE
                    (recoveryConfirm.tag as Button).visibility = View.VISIBLE
                    status.text = "IMPORTANT: write down this recovery code and keep it somewhere private and safe. It is shown only during setup.\n\n${setup.recoveryCodeForOneTimeDisplay}\n\nEnter it below to confirm. Do not share it with anyone."
                    pin.text.clear()
                    pinConfirm.text.clear()
                    firstPattern.clear()
                    secondPattern.clear()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = "Could not prepare Vault setup: ${error.message}. No key wrappers were saved."
                }
            } finally {
                normalizedPin.fill(0.toChar())
                pattern.fill(0.toChar())
            }
        }
    }

    private fun confirmAndSave() {
        if (isSavingRecovery) return
        val setup = pendingSetup ?: run {
            status.text = "Setup session expired. Please restart setup."
            return
        }
        val confirmation = recoveryConfirm.text.toString()
        isSavingRecovery = true
        recoveryConfirm.isEnabled = false
        (recoveryConfirm.tag as Button).isEnabled = false
        status.text = "Checking your recovery code and saving secure setup. Please wait..."

        setupExecutor.execute {
            try {
                setup.confirmRecoveryCodeAndSave(confirmation, database)
                runOnUiThread {
                    pendingSetup = null
                    isSavingRecovery = false
                    status.text = "Vault security setup saved. PIN, pattern, fingerprint wrapper, and recovery code are configured. Media encryption is not switched over yet."
                    recoveryConfirm.isEnabled = false
                    (recoveryConfirm.tag as Button).isEnabled = false
                    val done = Button(this).apply {
                        text = "Continue"
                        setOnClickListener { openMainScreen() }
                    }
                    (recoveryConfirm.parent as LinearLayout).addView(done)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    isSavingRecovery = false
                    recoveryConfirm.isEnabled = true
                    (recoveryConfirm.tag as Button).isEnabled = true
                    status.text = "Recovery code did not match or setup could not be saved: ${error.message}"
                }
            }
        }
    }

    private fun openMainScreen() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}

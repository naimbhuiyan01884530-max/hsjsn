package com.example

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Mode {
        LOCK,
        CHANGE,
        REMOVE
    }

    private lateinit var btnSelectPdf: MaterialButton
    private lateinit var tvSelectedFile: TextView
    private lateinit var tvLockStatus: TextView
    private lateinit var btnModeLock: MaterialButton
    private lateinit var btnModeChange: MaterialButton
    private lateinit var btnModeRemove: MaterialButton
    private lateinit var layoutCurrentPassword: LinearLayout
    private lateinit var layoutNewPassword: LinearLayout
    private lateinit var layoutConfirmPassword: LinearLayout
    private lateinit var etCurrentPassword: EditText
    private lateinit var etNewPassword: EditText
    private lateinit var etConfirmPassword: EditText
    private lateinit var tvPasswordStrength: TextView
    private lateinit var btnTogglePassword: MaterialButton
    private lateinit var btnAction: MaterialButton
    private lateinit var tvStatus: TextView

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    private var currentMode: Mode = Mode.LOCK
    private var passwordsVisible: Boolean = false
    private var isBusy: Boolean = false

    private var inputTempFile: File? = null
    private var pendingOutputTempFile: File? = null
    private var selectedFileName: String? = null
    private var isPdfEncrypted: Boolean? = null

    private val openPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            return@registerForActivityResult
        }
        handlePickedPdf(uri)
    }

    private val createPdfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        if (uri == null) {
            deleteOutputTempFile()
            setBusy(false)
            showStatus("Save cancelled. Temporary processed file deleted.", StatusType.INFO)
            return@registerForActivityResult
        }
        saveOutputToUri(uri)
    }

    private enum class StatusType {
        INFO,
        SUCCESS,
        ERROR
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        cleanupStaleCacheFiles()
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        updateModeUi()
        updatePasswordStrength("")
    }

    private fun bindViews() {
        btnSelectPdf = findViewById(R.id.btnSelectPdf)
        tvSelectedFile = findViewById(R.id.tvSelectedFile)
        tvLockStatus = findViewById(R.id.tvLockStatus)
        btnModeLock = findViewById(R.id.btnModeLock)
        btnModeChange = findViewById(R.id.btnModeChange)
        btnModeRemove = findViewById(R.id.btnModeRemove)
        layoutCurrentPassword = findViewById(R.id.layoutCurrentPassword)
        layoutNewPassword = findViewById(R.id.layoutNewPassword)
        layoutConfirmPassword = findViewById(R.id.layoutConfirmPassword)
        etCurrentPassword = findViewById(R.id.etCurrentPassword)
        etNewPassword = findViewById(R.id.etNewPassword)
        etConfirmPassword = findViewById(R.id.etConfirmPassword)
        tvPasswordStrength = findViewById(R.id.tvPasswordStrength)
        btnTogglePassword = findViewById(R.id.btnTogglePassword)
        btnAction = findViewById(R.id.btnAction)
        tvStatus = findViewById(R.id.tvStatus)
    }

    private fun setupListeners() {
        btnSelectPdf.setOnClickListener {
            if (!isBusy) {
                openPdfLauncher.launch(arrayOf("application/pdf"))
            }
        }

        btnModeLock.setOnClickListener {
            if (!isBusy) {
                currentMode = Mode.LOCK
                updateModeUi()
            }
        }

        btnModeChange.setOnClickListener {
            if (!isBusy) {
                currentMode = Mode.CHANGE
                updateModeUi()
            }
        }

        btnModeRemove.setOnClickListener {
            if (!isBusy) {
                currentMode = Mode.REMOVE
                updateModeUi()
            }
        }

        btnTogglePassword.setOnClickListener {
            passwordsVisible = !passwordsVisible
            applyPasswordVisibility()
        }

        etNewPassword.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updatePasswordStrength(s?.toString().orEmpty())
            }
        })

        btnAction.setOnClickListener {
            if (!isBusy) {
                processPdfAction()
            }
        }
    }

    private fun updateModeUi() {
        styleModeButton(btnModeLock, currentMode == Mode.LOCK)
        styleModeButton(btnModeChange, currentMode == Mode.CHANGE)
        styleModeButton(btnModeRemove, currentMode == Mode.REMOVE)

        when (currentMode) {
            Mode.LOCK -> {
                layoutCurrentPassword.visibility = View.GONE
                layoutNewPassword.visibility = View.VISIBLE
                layoutConfirmPassword.visibility = View.VISIBLE
                tvPasswordStrength.visibility = View.VISIBLE
                btnAction.setText(R.string.action_lock)
            }
            Mode.CHANGE -> {
                layoutCurrentPassword.visibility = View.VISIBLE
                layoutNewPassword.visibility = View.VISIBLE
                layoutConfirmPassword.visibility = View.VISIBLE
                tvPasswordStrength.visibility = View.VISIBLE
                btnAction.setText(R.string.action_change)
            }
            Mode.REMOVE -> {
                layoutCurrentPassword.visibility = View.VISIBLE
                layoutNewPassword.visibility = View.GONE
                layoutConfirmPassword.visibility = View.GONE
                tvPasswordStrength.visibility = View.GONE
                btnAction.setText(R.string.action_remove)
            }
        }
    }

    private fun styleModeButton(button: MaterialButton, selected: Boolean) {
        val bgColor = ContextCompat.getColor(
            this,
            if (selected) R.color.accent_primary else R.color.mode_unselected
        )
        val txtColor = ContextCompat.getColor(
            this,
            if (selected) R.color.text_primary else R.color.text_secondary
        )
        button.backgroundTintList = ColorStateList.valueOf(bgColor)
        button.setTextColor(txtColor)
    }

    private fun applyPasswordVisibility() {
        val method = if (passwordsVisible) {
            HideReturnsTransformationMethod.getInstance()
        } else {
            PasswordTransformationMethod.getInstance()
        }
        val fields = listOf(etCurrentPassword, etNewPassword, etConfirmPassword)
        for (field in fields) {
            val selStart = field.selectionStart
            val selEnd = field.selectionEnd
            field.transformationMethod = method
            if (selStart >= 0 && selEnd >= 0) {
                field.setSelection(selStart, selEnd)
            }
        }
        btnTogglePassword.setText(
            if (passwordsVisible) R.string.btn_hide_passwords else R.string.btn_show_passwords
        )
    }

    private fun updatePasswordStrength(password: String) {
        if (password.isEmpty()) {
            tvPasswordStrength.setText(R.string.strength_default)
            tvPasswordStrength.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            return
        }

        val hasUpper = password.any { it.isUpperCase() }
        val hasLower = password.any { it.isLowerCase() }
        val hasDigit = password.any { it.isDigit() }
        val hasSymbol = password.any { !it.isLetterOrDigit() }

        var score = 0
        if (password.length >= 8) score++
        if (password.length >= 12) score++
        if (hasUpper) score++
        if (hasLower) score++
        if (hasDigit) score++
        if (hasSymbol) score++

        when {
            password.length < 8 || score <= 2 -> {
                tvPasswordStrength.setText(R.string.strength_weak)
                tvPasswordStrength.setTextColor(ContextCompat.getColor(this, R.color.status_error))
            }
            score <= 4 -> {
                tvPasswordStrength.setText(R.string.strength_medium)
                tvPasswordStrength.setTextColor(ContextCompat.getColor(this, R.color.status_warning))
            }
            else -> {
                tvPasswordStrength.setText(R.string.strength_strong)
                tvPasswordStrength.setTextColor(ContextCompat.getColor(this, R.color.status_success))
            }
        }
    }

    private fun handlePickedPdf(uri: Uri) {
        deleteInputTempFile()
        deleteOutputTempFile()
        selectedFileName = null
        isPdfEncrypted = null

        tvSelectedFile.text = getString(R.string.no_file_selected)
        tvLockStatus.setText(R.string.lock_status_checking)
        tvLockStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        setBusy(true, "Inspecting selected PDF…")

        executor.execute {
            var tempFile: File? = null
            try {
                val displayName = queryDisplayName(uri) ?: "selected.pdf"
                tempFile = File.createTempFile("pdf_in_", ".pdf", cacheDir)
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IOException("Unable to open selected PDF file.")

                val encrypted = detectPdfEncryption(tempFile)

                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        tempFile.delete()
                        return@runOnUiThread
                    }
                    inputTempFile = tempFile
                    selectedFileName = displayName
                    isPdfEncrypted = encrypted

                    tvSelectedFile.text = displayName
                    if (encrypted) {
                        tvLockStatus.setText(R.string.lock_status_locked)
                        tvLockStatus.setTextColor(
                            ContextCompat.getColor(this, R.color.status_warning)
                        )
                        showStatus(
                            "Loaded encrypted PDF \"$displayName\". Use Change or Remove mode.",
                            StatusType.INFO
                        )
                    } else {
                        tvLockStatus.setText(R.string.lock_status_unlocked)
                        tvLockStatus.setTextColor(
                            ContextCompat.getColor(this, R.color.status_success)
                        )
                        showStatus(
                            "Loaded unlocked PDF \"$displayName\". Ready for AES-256 locking.",
                            StatusType.INFO
                        )
                    }
                    setBusy(false)
                }
            } catch (e: Exception) {
                tempFile?.delete()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    tvSelectedFile.setText(R.string.no_file_selected)
                    tvLockStatus.setText(R.string.lock_status_none)
                    tvLockStatus.setTextColor(
                        ContextCompat.getColor(this, R.color.text_secondary)
                    )
                    showStatus(
                        "Failed to read PDF: ${e.message ?: "File may be corrupted or invalid."}",
                        StatusType.ERROR
                    )
                    setBusy(false)
                }
            }
        }
    }

    private fun detectPdfEncryption(file: File): Boolean {
        var doc: PDDocument? = null
        return try {
            doc = PDDocument.load(file)
            false
        } catch (_: InvalidPasswordException) {
            true
        } finally {
            try {
                doc?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun processPdfAction() {
        val sourceFile = inputTempFile
        val encryptedState = isPdfEncrypted
        if (sourceFile == null || !sourceFile.exists() || encryptedState == null) {
            showStatus("Please select a valid PDF file first.", StatusType.ERROR)
            return
        }

        val currentPwd = etCurrentPassword.text?.toString().orEmpty()
        val newPwd = etNewPassword.text?.toString().orEmpty()
        val confirmPwd = etConfirmPassword.text?.toString().orEmpty()

        when (currentMode) {
            Mode.LOCK -> {
                if (encryptedState) {
                    showStatus(
                        "This PDF is already password-protected. Switch to Change or Remove mode.",
                        StatusType.ERROR
                    )
                    return
                }
                if (newPwd.isEmpty()) {
                    showStatus("Please enter a new password to lock the PDF.", StatusType.ERROR)
                    return
                }
                if (newPwd != confirmPwd) {
                    showStatus("New password and confirmation password do not match.", StatusType.ERROR)
                    return
                }
            }
            Mode.CHANGE -> {
                if (!encryptedState) {
                    showStatus(
                        "This PDF is not password-protected. Use Lock mode to encrypt it.",
                        StatusType.ERROR
                    )
                    return
                }
                if (currentPwd.isEmpty()) {
                    showStatus("Please enter the current PDF password.", StatusType.ERROR)
                    return
                }
                if (newPwd.isEmpty()) {
                    showStatus("Please enter a new password.", StatusType.ERROR)
                    return
                }
                if (newPwd != confirmPwd) {
                    showStatus("New password and confirmation password do not match.", StatusType.ERROR)
                    return
                }
            }
            Mode.REMOVE -> {
                if (!encryptedState) {
                    showStatus(
                        "This PDF is already unlocked. Nothing to remove.",
                        StatusType.ERROR
                    )
                    return
                }
                if (currentPwd.isEmpty()) {
                    showStatus("Please enter the current PDF password.", StatusType.ERROR)
                    return
                }
            }
        }

        deleteOutputTempFile()
        val modeSnapshot = currentMode
        val progressLabel = when (modeSnapshot) {
            Mode.LOCK -> "Encrypting PDF with AES-256…"
            Mode.CHANGE -> "Re-encrypting PDF with new AES-256 password…"
            Mode.REMOVE -> "Removing password protection…"
        }
        setBusy(true, progressLabel)

        executor.execute {
            var tempOut: File? = null
            try {
                tempOut = File.createTempFile("pdf_out_", ".pdf", cacheDir)

                when (modeSnapshot) {
                    Mode.LOCK -> {
                        val policy = StandardProtectionPolicy(
                            newPwd,
                            newPwd,
                            AccessPermission()
                        ).apply {
                            encryptionKeyLength = 256
                        }
                        var doc: PDDocument? = null
                        try {
                            doc = PDDocument.load(sourceFile)
                            doc.protect(policy)
                            doc.save(tempOut)
                        } finally {
                            try {
                                doc?.close()
                            } catch (_: Exception) {
                            }
                        }
                        verifyEncryptedOutput(tempOut)
                    }
                    Mode.CHANGE -> {
                        val policy = StandardProtectionPolicy(
                            newPwd,
                            newPwd,
                            AccessPermission()
                        ).apply {
                            encryptionKeyLength = 256
                        }
                        var doc: PDDocument? = null
                        try {
                            doc = PDDocument.load(sourceFile, currentPwd)
                            doc.setAllSecurityToBeRemoved(true)
                            doc.protect(policy)
                            doc.save(tempOut)
                        } finally {
                            try {
                                doc?.close()
                            } catch (_: Exception) {
                            }
                        }
                        verifyEncryptedOutput(tempOut)
                    }
                    Mode.REMOVE -> {
                        var doc: PDDocument? = null
                        try {
                            doc = PDDocument.load(sourceFile, currentPwd)
                            doc.setAllSecurityToBeRemoved(true)
                            doc.save(tempOut)
                        } finally {
                            try {
                                doc?.close()
                            } catch (_: Exception) {
                            }
                        }
                        verifyUnlockedOutput(tempOut)
                    }
                }

                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        tempOut.delete()
                        return@runOnUiThread
                    }
                    pendingOutputTempFile = tempOut
                    showStatus("Verified! Choose where to save the PDF…", StatusType.INFO)
                    createPdfLauncher.launch(buildSuggestedFileName(modeSnapshot))
                }
            } catch (_: InvalidPasswordException) {
                tempOut?.delete()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    showStatus("Incorrect current password. Please try again.", StatusType.ERROR)
                }
            } catch (e: Exception) {
                tempOut?.delete()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    showStatus(
                        "Operation failed: ${e.message ?: "Unexpected PDF error."}",
                        StatusType.ERROR
                    )
                }
            }
        }
    }

    private fun verifyEncryptedOutput(outputFile: File) {
        var verifyDoc: PDDocument? = null
        var threwInvalidPassword = false
        try {
            verifyDoc = PDDocument.load(outputFile)
        } catch (_: InvalidPasswordException) {
            threwInvalidPassword = true
        } finally {
            try {
                verifyDoc?.close()
            } catch (_: Exception) {
            }
        }
        if (!threwInvalidPassword) {
            throw IllegalStateException("Security check failed: output PDF was not encrypted.")
        }
    }

    private fun verifyUnlockedOutput(outputFile: File) {
        var verifyDoc: PDDocument? = null
        try {
            verifyDoc = PDDocument.load(outputFile)
        } finally {
            try {
                verifyDoc?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveOutputToUri(destUri: Uri) {
        val outputTemp = pendingOutputTempFile
        if (outputTemp == null || !outputTemp.exists()) {
            setBusy(false)
            showStatus("Temporary output file missing. Please run the operation again.", StatusType.ERROR)
            return
        }

        val completedMode = currentMode
        setBusy(true, "Saving PDF to selected location…")

        executor.execute {
            try {
                contentResolver.openOutputStream(destUri)?.use { outStream ->
                    FileInputStream(outputTemp).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                    outStream.flush()
                } ?: throw IOException("Unable to open destination file for writing.")

                val savedName = queryDisplayName(destUri) ?: buildSuggestedFileName(completedMode)

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    clearPasswordFields()
                    val successText = when (completedMode) {
                        Mode.LOCK -> "Saved AES-256 locked PDF as \"$savedName\"."
                        Mode.CHANGE -> "Saved PDF with new AES-256 password as \"$savedName\"."
                        Mode.REMOVE -> "Saved unlocked PDF as \"$savedName\"."
                    }
                    setBusy(false)
                    showStatus(successText, StatusType.SUCCESS)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    showStatus(
                        "Failed to save PDF: ${e.message ?: "Write error."}",
                        StatusType.ERROR
                    )
                }
            } finally {
                outputTemp.delete()
                runOnUiThread {
                    if (pendingOutputTempFile == outputTemp) {
                        pendingOutputTempFile = null
                    }
                }
            }
        }
    }

    private fun clearPasswordFields() {
        etCurrentPassword.text?.clear()
        etNewPassword.text?.clear()
        etConfirmPassword.text?.clear()
        updatePasswordStrength("")
    }

    private fun setBusy(busy: Boolean, progressMessage: String? = null) {
        isBusy = busy
        btnAction.isEnabled = !busy
        btnSelectPdf.isEnabled = !busy
        btnModeLock.isEnabled = !busy
        btnModeChange.isEnabled = !busy
        btnModeRemove.isEnabled = !busy

        if (busy && progressMessage != null) {
            showStatus(progressMessage, StatusType.INFO)
        }
    }

    private fun showStatus(message: String, type: StatusType) {
        tvStatus.text = message
        val colorRes = when (type) {
            StatusType.INFO -> R.color.text_secondary
            StatusType.SUCCESS -> R.color.status_success
            StatusType.ERROR -> R.color.status_error
        }
        tvStatus.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun buildSuggestedFileName(mode: Mode): String {
        val raw = selectedFileName ?: "document.pdf"
        val base = raw.replace(Regex("(?i)\\.pdf$"), "")
        val prefix = when (mode) {
            Mode.LOCK -> "locked_"
            Mode.CHANGE -> "updated_"
            Mode.REMOVE -> "unlocked_"
        }
        return "$prefix$base.pdf"
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else {
                        null
                    }
                }
        } catch (_: Exception) {
            null
        }
    }

    private fun deleteInputTempFile() {
        inputTempFile?.delete()
        inputTempFile = null
    }

    private fun deleteOutputTempFile() {
        pendingOutputTempFile?.delete()
        pendingOutputTempFile = null
    }

    private fun cleanupStaleCacheFiles() {
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("pdf_in_") || file.name.startsWith("pdf_out_")) {
                file.delete()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        deleteInputTempFile()
        deleteOutputTempFile()
        executor.shutdownNow()
    }
}

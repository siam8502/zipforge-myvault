package com.myvault.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var telegram: TelegramManager
    private val vaultDir by lazy { File(filesDir, "myvault_files").apply { mkdirs() } }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importFile(uri)
    }
    private val multiPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { importFile(it) }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            getSharedPreferences("backup", MODE_PRIVATE).edit().putString("folder_uri", uri.toString()).apply()
            scheduleBackup(false)
            web.evaluateJavascript("window.refreshBackupStatus && window.refreshBackupStatus()", null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telegram = TelegramManager(this)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "AndroidVault")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    inner class Bridge {
        @JavascriptInterface fun chooseFile() { runOnUiThread { picker.launch(arrayOf("*/*")) } }
        @JavascriptInterface fun chooseMultipleFiles() { runOnUiThread { multiPicker.launch(arrayOf("*/*")) } }
        @JavascriptInterface fun chooseBackupFolder() { runOnUiThread { folderPicker.launch(null) } }
        @JavascriptInterface fun autoBackupEnabled(): String = getSharedPreferences("backup", MODE_PRIVATE).getBoolean("enabled", false).toString()
        @JavascriptInterface fun backupStatus(): String {
            val p = getSharedPreferences("backup", MODE_PRIVATE)
            return when { p.getString("folder_uri", null) == null -> "Choose a folder first"; p.getBoolean("enabled", false) -> "Automatic local folder copy enabled"; else -> "Folder selected · automatic local copy paused" }
        }
        @JavascriptInterface fun setAutoBackup(enabled: Boolean) {
            getSharedPreferences("backup", MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
            scheduleBackup(enabled)
            runOnUiThread { web.evaluateJavascript("window.refreshBackupStatus && window.refreshBackupStatus()", null) }
        }
        @JavascriptInterface fun runBackupNow(): String {
            val p = getSharedPreferences("backup", MODE_PRIVATE)
            val uri = p.getString("folder_uri", null) ?: return "Choose an automatic backup folder first."
            return try {
                p.edit().putBoolean("enabled", true).apply()
                val request = androidx.work.OneTimeWorkRequestBuilder<BackupWorker>().build()
                WorkManager.getInstance(this@MainActivity).enqueue(request)
                "Backup queued. It will copy selected-folder contents into this app's local storage."
            } catch (_: Exception) { "Could not start backup. Enable automatic backup and try again." }
        }
        @JavascriptInterface fun listFiles(): String {
            val arr = JSONArray()
            vaultDir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
                arr.put(JSONObject().put("name", it.name).put("size", it.length())
                    .put("modified", it.lastModified()))
            }
            return arr.toString()
        }
        @JavascriptInterface fun saveTelegramConfig(apiId: String, apiHash: String, channelName: String): String {
            if (apiId.toIntOrNull() == null || apiId.isBlank() || !apiHash.matches(Regex("[A-Fa-f0-9]{20,80}"))) return "Invalid API ID or API hash format. Check my.telegram.org."
            return try {
                val payload = JSONObject().put("api_id", apiId.trim()).put("api_hash", apiHash.trim()).put("channel", channelName.trim().ifBlank { "MyVault Backup" }).toString()
                val encrypted = encryptSecret(payload)
                getSharedPreferences("telegram_secure", MODE_PRIVATE).edit().putString("config", encrypted).apply()
                "Telegram API details saved encrypted on this device. You can now connect using TDLib."
            } catch (e: Exception) { "Could not securely save Telegram settings: ${e.message ?: "unknown error"}" }
        }
        @JavascriptInterface fun telegramSetupStatus(): String = if (getSharedPreferences("telegram_secure", MODE_PRIVATE).contains("config")) "API details saved on this device · ${telegram.status()}" else "API details not configured"
        @JavascriptInterface fun clearTelegramConfig(): String {
            getSharedPreferences("telegram_secure", MODE_PRIVATE).edit().clear().apply()
            return "Saved Telegram API settings cleared from this device."
        }
        @JavascriptInterface fun connectTelegram(): String = telegram.connect()
        @JavascriptInterface fun submitTelegramPhone(phone: String): String = telegram.submitPhone(phone)
        @JavascriptInterface fun submitTelegramCode(code: String): String = telegram.submitCode(code)
        @JavascriptInterface fun submitTelegramPassword(password: String): String = telegram.submitPassword(password)
        @JavascriptInterface fun refreshTelegramChannels(): String = telegram.refreshChannels()
        @JavascriptInterface fun selectTelegramChannel(chatId: String): String = chatId.toLongOrNull()?.let { telegram.selectChannel(it) } ?: "Invalid channel selection."
        @JavascriptInterface fun uploadTelegramFiles(): String = telegram.uploadLocalFiles()
        @JavascriptInterface fun setTelegramBackgroundBackup(enabled: Boolean) {
            getSharedPreferences("telegram_secure", MODE_PRIVATE).edit().putBoolean("background_backup", enabled).apply()
            scheduleTelegramBackup(enabled)
        }
        @JavascriptInterface fun telegramBackgroundBackupEnabled(): String = getSharedPreferences("telegram_secure", MODE_PRIVATE).getBoolean("background_backup", false).toString()
        @JavascriptInterface fun telegramBackgroundBackupStatus(): String = getSharedPreferences("telegram_secure", MODE_PRIVATE).getString("last_background_backup", "No background Telegram backup yet.") ?: "No background Telegram backup yet."
        @JavascriptInterface fun runTelegramBackupNow(): String {
            val p = getSharedPreferences("telegram_secure", MODE_PRIVATE)
            if (!p.contains("selected_channel_id")) return "Select a Telegram backup channel first."
            val request = OneTimeWorkRequestBuilder<TelegramBackupWorker>()
                .setInputData(Data.Builder().putBoolean("manual", true).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(this@MainActivity).enqueueUniqueWork("myvault_telegram_manual", ExistingWorkPolicy.KEEP, request)
            return "Telegram backup queued. Android will run it when network is available."
        }
        @JavascriptInterface fun listTelegramBackupFiles(): String = telegram.listBackupFiles()
        @JavascriptInterface fun downloadTelegramBackupFile(fileId: String, name: String): String = fileId.toIntOrNull()?.let { telegram.downloadBackupFile(it, name) } ?: "Invalid Telegram file ID."
        @JavascriptInterface fun telegramConnectionStatus(): String = telegram.status()
        @JavascriptInterface fun logoutTelegram(): String = telegram.logout()
        @JavascriptInterface fun setTelegramAutoUpload(enabled: Boolean) { getSharedPreferences("telegram_secure", MODE_PRIVATE).edit().putBoolean("auto_upload_imports", enabled).apply(); if (enabled) enqueueTelegramBackup() }
        @JavascriptInterface fun telegramAutoUploadEnabled(): String = getSharedPreferences("telegram_secure", MODE_PRIVATE).getBoolean("auto_upload_imports", false).toString()
        @JavascriptInterface fun appVersion(): String = BuildConfig.VERSION_NAME
        @JavascriptInterface fun openUrl(url: String) {
            if (url.startsWith("https://")) runOnUiThread {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
    }

    internal fun dispatchTelegramEvent(event: JSONObject) {
        if (::web.isInitialized) web.evaluateJavascript("window.onTelegramEvent && window.onTelegramEvent(${event});", null)
    }

    private fun encryptSecret(plain: String): String {
        val alias = "myvault_telegram_config_key"
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        var key = ks.getKey(alias, null) as? SecretKey
        if (key == null) {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
            key = generator.generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    internal fun decryptTelegramConfig(encoded: String): String {
        return decryptSecretInternal(encoded)
    }

    private fun decryptSecretInternal(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        require(raw.size > 12) { "Invalid encrypted settings" }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey("myvault_telegram_config_key", null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
    }

    private fun readTelegramConfigForNativeModule(): JSONObject? {
        val encrypted = getSharedPreferences("telegram_secure", MODE_PRIVATE).getString("config", null) ?: return null
        return try { JSONObject(decryptSecretInternal(encrypted)) } catch (_: Exception) { null }
    }

    private fun scheduleTelegramBackup(enabled: Boolean) {
        val wm = WorkManager.getInstance(this)
        if (enabled) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = PeriodicWorkRequestBuilder<TelegramBackupWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build()
            wm.enqueueUniquePeriodicWork("myvault_telegram_background_backup", ExistingPeriodicWorkPolicy.UPDATE, request)
            enqueueTelegramBackup()
        } else wm.cancelUniqueWork("myvault_telegram_background_backup")
    }

    private fun enqueueTelegramBackup() {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<TelegramBackupWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(this).enqueueUniqueWork("myvault_telegram_import_backup", ExistingWorkPolicy.KEEP, request)
    }

    private fun scheduleBackup(enabled: Boolean) {
        val wm = WorkManager.getInstance(this)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork("myvault_automatic_backup", ExistingPeriodicWorkPolicy.UPDATE, request)
        } else wm.cancelUniqueWork("myvault_automatic_backup")
    }

    private fun importFile(uri: Uri) {
        try {
            val original = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Imported_file"
            val safeName = original.replace(Regex("[^A-Za-z0-9._-]"), "_")
            var destination = File(vaultDir, safeName)
            var i = 1
            while (destination.exists()) {
                val dot = safeName.lastIndexOf('.')
                val name = if (dot > 0) safeName.substring(0, dot) else safeName
                val ext = if (dot > 0) safeName.substring(dot) else ""
                destination = File(vaultDir, "${name}_$i$ext")
                i++
            }
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destination).use { output -> input.copyTo(output) }
            }
            val result = JSONObject().put("ok", true).put("name", destination.name)
                .put("size", destination.length())
            web.evaluateJavascript("window.onMyVaultImport && window.onMyVaultImport(${result});", null)
            val tgPrefs = getSharedPreferences("telegram_secure", MODE_PRIVATE)
            if (tgPrefs.getBoolean("auto_upload_imports", false)) {
                val queued = telegram.uploadFile(destination)
                if (!queued && tgPrefs.getBoolean("background_backup", false)) enqueueTelegramBackup()
            } else if (tgPrefs.getBoolean("background_backup", false)) enqueueTelegramBackup()
        } catch (e: Exception) {
            val result = JSONObject().put("ok", false).put("error", e.message ?: "Import failed")
            web.evaluateJavascript("window.onMyVaultImport && window.onMyVaultImport(${result});", null)
        }
    }

    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

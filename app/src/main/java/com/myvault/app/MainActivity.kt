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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val vaultDir by lazy { File(filesDir, "myvault_files").apply { mkdirs() } }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        @JavascriptInterface fun chooseFile() {
            runOnUiThread { picker.launch(arrayOf("*/*")) }
        }
        @JavascriptInterface fun listFiles(): String {
            val arr = JSONArray()
            vaultDir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
                arr.put(JSONObject().put("name", it.name).put("size", it.length())
                    .put("modified", it.lastModified()))
            }
            return arr.toString()
        }
        @JavascriptInterface fun appVersion(): String = BuildConfig.VERSION_NAME
        @JavascriptInterface fun openUrl(url: String) {
            if (url.startsWith("https://")) runOnUiThread {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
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
        } catch (e: Exception) {
            val result = JSONObject().put("ok", false).put("error", e.message ?: "Import failed")
            web.evaluateJavascript("window.onMyVaultImport && window.onMyVaultImport(${result});", null)
        }
    }

    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

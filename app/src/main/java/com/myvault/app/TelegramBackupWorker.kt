package com.myvault.app

import android.content.Context
import android.os.Build
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64

/** Runs after the UI is gone. TDLib's on-device database keeps the user session between runs. */
class TelegramBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("telegram_secure", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("background_backup", false) && !inputData.getBoolean("manual", false)) return Result.success()
        setForeground(createForegroundInfo())
        val chatId = prefs.getString("selected_channel_id", null)?.toLongOrNull() ?: return Result.failure()
        val liveManager = TelegramSessionRegistry.manager
        if (liveManager != null && liveManager.hasClient()) {
            if (!liveManager.isReady()) return Result.retry()
            val result = liveManager.uploadLocalFiles()
            prefs.edit().putString("last_background_backup", "${result} · ${System.currentTimeMillis()}").apply()
            return Result.success()
        }
        val cfg = readConfig() ?: return Result.failure()
        val root = File(applicationContext.filesDir, "myvault_files")
        val files = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        if (files.isEmpty()) return Result.success()

        val ready = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val clientRef = arrayOfNulls<Client>(1)
        val authError = arrayOfNulls<String>(1)
        val pendingFiles = java.util.concurrent.ConcurrentHashMap<Int, File>()
        val uploadResults = java.util.concurrent.atomic.AtomicInteger(0)
        val uploadedPrefs = applicationContext.getSharedPreferences("telegram_upload_index", Context.MODE_PRIVATE)
        try {
            System.loadLibrary("tdjni")
            Client.execute(TdApi.SetLogVerbosityLevel(0))
            val client = Client.create({ update ->
                when (update) {
                    is TdApi.UpdateAuthorizationState -> when (val s = update.authorizationState) {
                        is TdApi.AuthorizationStateWaitTdlibParameters -> {
                            val base = File(applicationContext.filesDir, "tdlib").apply { mkdirs() }
                            val fdir = File(base, "files").apply { mkdirs() }
                            val p = TdApi.SetTdlibParameters().apply {
                                useTestDc = false; databaseDirectory = base.absolutePath; filesDirectory = fdir.absolutePath
                                useFileDatabase = true; useChatInfoDatabase = true; useMessageDatabase = true
                                useSecretChats = false; apiId = cfg.optString("api_id").toInt(); apiHash = cfg.optString("api_hash")
                                systemLanguageCode = java.util.Locale.getDefault().language.ifBlank { "en" }
                                deviceModel = Build.MODEL ?: "Android"; systemVersion = Build.VERSION.RELEASE ?: "Android"
                                applicationVersion = "MyVault ${BuildConfig.VERSION_NAME}"; enableStorageOptimizer = true; ignoreFileNames = false
                            }
                            clientRef[0]?.send(p) { }
                        }
                        is TdApi.AuthorizationStateWaitEncryptionKey -> clientRef[0]?.send(TdApi.CheckDatabaseEncryptionKey()) { }
                        is TdApi.AuthorizationStateReady -> ready.countDown()
                        is TdApi.AuthorizationStateWaitPhoneNumber,
                        is TdApi.AuthorizationStateWaitCode,
                        is TdApi.AuthorizationStateWaitPassword,
                        is TdApi.AuthorizationStateWaitRegistration -> { authError[0] = "Open MyVault and complete Telegram login before background backup."; ready.countDown() }
                        is TdApi.AuthorizationStateClosed -> closed.countDown()
                        else -> Unit
                    }
                    else -> Unit
                }
            }, { }, { })
            clientRef[0] = client
            if (!ready.await(75, TimeUnit.SECONDS)) return Result.retry()
            if (authError[0] != null) return Result.retry()

            var failed = 0
            for (file in files) {
                if (isStopped) return Result.retry()
                val fingerprint = "${file.name}:${file.length()}:${file.lastModified()}"
                if (uploadedPrefs.getBoolean(fingerprint, false)) continue
                val done = CountDownLatch(1)
                var success = false
                val content = TdApi.InputMessageDocument(TdApi.InputFileLocal(file.absolutePath), null, false, null)
                val req = TdApi.SendMessage().apply { chatId = chatId; inputMessageContent = content }
                client.send(req) { result ->
                    if (result is TdApi.Message) success = true
                    done.countDown()
                }
                if (done.await(8, TimeUnit.MINUTES) && success) {
                    uploadedPrefs.edit().putBoolean(fingerprint, true).apply()
                    uploadResults.incrementAndGet()
                } else failed++
            }
            prefs.edit().putString("last_background_backup", "${uploadResults.get()} uploaded · $failed failed · ${System.currentTimeMillis()}").apply()
            client.send(TdApi.Close()) { }
            closed.await(10, TimeUnit.SECONDS)
            return if (failed > 0) Result.retry() else Result.success()
        } catch (_: Exception) {
            try { clientRef[0]?.send(TdApi.Close()) { } } catch (_: Exception) { }
            return Result.retry()
        }
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("myvault_backup", "MyVault backup", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, "myvault_backup")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("MyVault Telegram backup")
            .setContentText("Checking files and uploading your backup securely")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(4102, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(4102, notification)
    }

    private fun readConfig(): JSONObject? = try {
        val encoded = applicationContext.getSharedPreferences("telegram_secure", Context.MODE_PRIVATE).getString("config", null) ?: return null
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey("myvault_telegram_config_key", null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        JSONObject(String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8))
    } catch (_: Exception) { null }
}

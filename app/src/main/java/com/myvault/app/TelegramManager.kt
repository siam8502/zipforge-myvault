package com.myvault.app

import android.content.Context
import android.os.Build
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Shares the active TDLib client with WorkManager while the app process is alive. */
object TelegramSessionRegistry { @Volatile var manager: TelegramManager? = null }

/** Real Telegram user-account integration using Telegram's TDLib JNI API. */
class TelegramManager(private val context: Context) {
    init { TelegramSessionRegistry.manager = this }

    @Volatile private var client: Client? = null
    @Volatile private var ready = false
    @Volatile private var selectedChatId: Long? = null
    private val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    private val channelSupergroupIds = ConcurrentHashMap.newKeySet<Long>()
    private val downloadable = ConcurrentHashMap<Int, String>()
    private val prefs = context.getSharedPreferences("telegram_secure", Context.MODE_PRIVATE)

    @Synchronized fun connect(): String {
        if (client != null) return "Telegram connection is already starting or active."
        val encrypted = prefs.getString("config", null) ?: return "Save your Telegram API ID and hash first."
        val config = try { JSONObject((context as MainActivity).decryptTelegramConfig(encrypted)) }
        catch (_: Exception) { return "Could not read encrypted Telegram settings. Please save them again." }
        val apiId = config.optString("api_id").toIntOrNull() ?: return "Invalid Telegram API ID."
        val apiHash = config.optString("api_hash")
        if (apiHash.isBlank()) return "Telegram API hash is missing."
        return try {
            System.loadLibrary("tdjni")
            Client.execute(TdApi.SetLogVerbosityLevel(1))
            client = Client.create({ update -> handleUpdate(update) }, { err -> emit("error", err.toString()) }, { err -> emit("error", err.toString()) })
            emit("status", "Starting secure Telegram connection…")
            "TDLib started. Follow the login prompt below."
        } catch (e: Throwable) {
            client = null
            "TDLib could not start: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun handleUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> handleAuth(update.authorizationState)
            is TdApi.UpdateNewChat -> chats[update.chat.id] = update.chat
            is TdApi.UpdateChatTitle -> chats[update.chatId]?.let { it.title = update.title }
            is TdApi.UpdateFile -> {
                val f = update.file
                if (f.local.isDownloadingCompleted && f.local.path.isNotBlank()) {
                    val name = downloadable.remove(f.id) ?: "telegram_file_${f.id}"
                    try {
                        val targetDir = File(context.filesDir, "myvault_files/Restored").apply { mkdirs() }
                        val target = File(targetDir, name).let { original ->
                            if (!original.exists()) original else File(targetDir, "${System.currentTimeMillis()}_${name}")
                        }
                        File(f.local.path).copyTo(target, overwrite = false)
                        emit("download", JSONObject().put("name", target.name).put("ok", true).put("path", target.absolutePath))
                    } catch (e: Exception) { emit("download", JSONObject().put("name", name).put("ok", false).put("error", e.message ?: "Copy failed")) }
                }
            }
        }
    }

    private fun handleAuth(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val cfg = readConfig() ?: return emit("error", "Telegram settings are missing.")
                val base = File(context.filesDir, "tdlib").apply { mkdirs() }
                val files = File(base, "files").apply { mkdirs() }
                val p = TdApi.SetTdlibParameters().apply {
                    useTestDc = false
                    databaseDirectory = base.absolutePath
                    filesDirectory = files.absolutePath
                    useFileDatabase = true
                    useChatInfoDatabase = true
                    useMessageDatabase = true
                    useSecretChats = false
                    apiId = cfg.optString("api_id").toInt()
                    apiHash = cfg.optString("api_hash")
                    systemLanguageCode = java.util.Locale.getDefault().language.ifBlank { "en" }
                    deviceModel = Build.MODEL ?: "Android"
                    systemVersion = Build.VERSION.RELEASE ?: "Android"
                    applicationVersion = "MyVault ${BuildConfig.VERSION_NAME}"
                    enableStorageOptimizer = true
                    ignoreFileNames = false
                }
                send(p)
            }
            is TdApi.AuthorizationStateWaitEncryptionKey -> send(TdApi.CheckDatabaseEncryptionKey())
            is TdApi.AuthorizationStateWaitPhoneNumber -> emit("auth", "phone")
            is TdApi.AuthorizationStateWaitCode -> emit("auth", "code")
            is TdApi.AuthorizationStateWaitPassword -> emit("auth", "password")
            is TdApi.AuthorizationStateReady -> {
                ready = true
                emit("auth", "ready")
                emit("status", "Telegram connected. Loading your chats…")
                loadChats()
            }
            is TdApi.AuthorizationStateLoggingOut -> emit("status", "Logging out…")
            is TdApi.AuthorizationStateClosing -> emit("status", "Closing Telegram session…")
            is TdApi.AuthorizationStateClosed -> { ready = false; client = null; emit("status", "Telegram session closed.") }
            is TdApi.AuthorizationStateWaitRegistration -> emit("error", "This Telegram account requires registration before it can connect.")
        }
    }

    fun submitPhone(phone: String): String {
        if (phone.trim().length < 6) return "Enter your phone number with country code."
        send(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null))
        return "Phone number submitted. Wait for Telegram's verification code."
    }
    fun submitCode(code: String): String {
        if (code.trim().length < 3) return "Enter the verification code."
        send(TdApi.CheckAuthenticationCode(code.trim()))
        return "Verification code submitted."
    }
    fun submitPassword(password: String): String {
        if (password.isBlank()) return "Enter your Telegram 2-step verification password."
        send(TdApi.CheckAuthenticationPassword(password))
        return "Password submitted securely to Telegram."
    }

    private fun loadChats() {
        send(TdApi.GetChats(TdApi.ChatListMain(), 200))
    }
    private fun handleResult(obj: TdApi.Object) {
        when (obj) {
            is TdApi.Error -> emit("error", "Telegram error ${obj.code}: ${obj.message}")
            is TdApi.Chats -> obj.chatIds.forEach { id -> send(TdApi.GetChat(id)) }
            is TdApi.Messages -> obj.messages.forEach { message ->
                val content = message.content
                if (content is TdApi.MessageDocument) {
                    val doc = content.document
                    emit("backup_file", JSONObject().put("id", doc.document.id).put("name", doc.fileName).put("size", doc.document.size.toString()))
                } else if (content is TdApi.MessagePhoto) {
                    val photo = content.photo
                    val best = photo.sizes.maxByOrNull { it.photo.size }
                    if (best != null) emit("backup_file", JSONObject().put("id", best.photo.id).put("name", "photo_${message.id}.jpg").put("size", best.photo.size.toString()))
                }
            }
            is TdApi.Chat -> {
                chats[obj.id] = obj
                if (obj.type is TdApi.ChatTypeSupergroup) {
                    val type = obj.type as TdApi.ChatTypeSupergroup
                    send(TdApi.GetSupergroup(type.supergroupId))
                }
            }
            is TdApi.Supergroup -> {
                if (obj.isChannel) {
                    channelSupergroupIds.add(obj.id)
                    val chat = chats.values.firstOrNull { it.type is TdApi.ChatTypeSupergroup && (it.type as TdApi.ChatTypeSupergroup).supergroupId == obj.id }
                    if (chat != null) emit("channel", JSONObject().put("id", chat.id.toString()).put("title", chat.title))
                }
            }
            is TdApi.Ok -> emit("status", "Telegram request completed.")
            else -> { /* Other updates/results are intentionally ignored. */ }
        }
    }

    fun selectChannel(chatId: Long): String {
        val chat = chats[chatId] ?: return "That chat is not in the loaded chat list. Refresh chats and try again."
        if (chat.type !is TdApi.ChatTypeSupergroup || !channelSupergroupIds.contains((chat.type as TdApi.ChatTypeSupergroup).supergroupId)) return "Choose a broadcast channel, not a private chat or group."
        selectedChatId = chatId
        prefs.edit().putString("selected_channel_id", chatId.toString()).apply()
        emit("selected", chat.title)
        return "Backup channel selected: ${chat.title}"
    }

    fun refreshChannels(): String {
        if (!ready) return "Connect your Telegram account first."
        chats.clear(); channelSupergroupIds.clear(); send(TdApi.GetChats(TdApi.ChatListMain(), 200))
        return "Refreshing your Telegram chat list. Channels will appear as they load."
    }

    fun uploadLocalFiles(): String {
        if (!ready) return "Connect Telegram first."
        val id = selectedChatId ?: prefs.getString("selected_channel_id", null)?.toLongOrNull()
            ?: return "Select your private MyVault Backup channel first."
        selectedChatId = id
        val dir = File(context.filesDir, "myvault_files")
        val files = dir.walkTopDown().filter { it.isFile && !it.parentFile?.name.equals("Restored", ignoreCase = true) }.toList()
        if (files.isEmpty()) return "No imported files found. Import photos or documents into MyVault first."
        var queued = 0
        files.forEach { file -> if (uploadFile(file)) queued++ }
        emit("status", "$queued file(s) queued for upload to your selected Telegram channel.")
        return "$queued file(s) queued. Keep MyVault open until uploads finish."
    }

    fun uploadFile(file: File): Boolean {
        if (!ready || !file.isFile) return false
        val id = selectedChatId ?: prefs.getString("selected_channel_id", null)?.toLongOrNull() ?: return false
        val content = TdApi.InputMessageDocument(TdApi.InputFileLocal(file.absolutePath), null, false, null)
        val request = TdApi.SendMessage().apply { chatId = id; inputMessageContent = content }
        send(request) { result ->
            if (result is TdApi.Message) emit("upload", JSONObject().put("name", file.name).put("ok", true).put("messageId", result.id.toString()))
            else if (result is TdApi.Error) emit("upload", JSONObject().put("name", file.name).put("ok", false).put("error", result.message))
        }
        return true
    }


    fun listBackupFiles(): String {
        if (!ready) return "Connect Telegram first."
        val id = selectedChatId ?: prefs.getString("selected_channel_id", null)?.toLongOrNull()
            ?: return "Select your backup channel first."
        send(TdApi.GetChatHistory(id, 0, 0, 100, false))
        return "Loading recent backup files from Telegram…"
    }

    fun downloadBackupFile(fileId: Int, name: String): String {
        if (!ready) return "Connect Telegram first."
        if (fileId <= 0) return "Invalid Telegram file identifier."
        downloadable[fileId] = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "telegram_file_$fileId" }
        send(TdApi.DownloadFile(fileId, 32, 0, 0, false))
        return "Download requested. MyVault will save it under Files/Restored when Telegram finishes."
    }

    fun isReady(): Boolean = ready
    fun hasClient(): Boolean = client != null
    fun status(): String = when { ready -> "Telegram connected"; client != null -> "Telegram login in progress"; else -> "Telegram not connected" }

    fun logout(): String {
        if (client == null) return "No Telegram session is active."
        send(TdApi.LogOut())
        selectedChatId = null
        prefs.edit().remove("selected_channel_id").apply()
        return "Telegram logout requested."
    }

    private fun readConfig(): JSONObject? = try {
        val encrypted = prefs.getString("config", null) ?: return null
        JSONObject((context as MainActivity).decryptTelegramConfig(encrypted))
    } catch (_: Exception) { null }

    private fun send(function: TdApi.Function<*>, handler: Client.ResultHandler? = null) {
        val c = client ?: return emit("error", "Telegram client is not initialized.")
        c.send(function, handler ?: Client.ResultHandler { result -> handleResult(result) })
    }
    private fun emit(type: String, value: Any) {
        val data = JSONObject().put("type", type).put("value", value)
        (context as? MainActivity)?.runOnUiThread {
            (context as MainActivity).dispatchTelegramEvent(data)
        }
    }
}

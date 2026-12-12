package com.myvault.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileOutputStream

class BackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("backup", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("enabled", false)) return Result.success()
        val uriText = prefs.getString("folder_uri", null) ?: return Result.success()
        return try {
            val root = Uri.parse(uriText)
            val out = File(applicationContext.filesDir, "myvault_files/AutomaticBackup").apply { mkdirs() }
            val count = copyTree(root, out)
            prefs.edit().putString("last_run", "Automatic backup checked. $count file(s) copied locally.").apply()
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }

    private fun copyTree(treeUri: Uri, destination: File): Int {
        val resolver = applicationContext.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        return copyDocument(treeUri, destination, true)
    }

    private fun copyDocument(uri: Uri, destination: File, isTree: Boolean = false): Int {
        val resolver = applicationContext.contentResolver
        val documentId = if (isTree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, documentId)
        var copied = 0
        resolver.query(childrenUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = (c.getString(1) ?: "backup_item").replace(Regex("[^A-Za-z0-9._-]"), "_")
                val mime = c.getString(2); val child = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    copied += copyDocument(child, File(destination, name).apply { mkdirs() })
                } else {
                    val target = File(destination, name)
                    val size = if (c.isNull(3)) -1L else c.getLong(3)
                    if (!target.exists() || (size >= 0 && target.length() != size)) {
                        resolver.openInputStream(child)?.use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
                        copied++
                    }
                }
            }
        }
        return copied
    }
}

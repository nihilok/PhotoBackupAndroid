package com.photobackup.app.helpers

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast

class DirectoryPickerHelper(private val context: Context, private val onDirectoryAdded: (String) -> Unit) {
    fun handleSelectedDirectory(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val documentId = DocumentsContract.getTreeDocumentId(uri)
            val dirPath = if (documentId.contains(":")) {
                "/" + documentId.substringAfter(":")
            } else {
                documentId
            }
            onDirectoryAdded(dirPath)
            Toast.makeText(context, "Directory added: $dirPath", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Failed to add directory: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}


package com.photobackup.app.utils

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.provider.MediaStore
import com.photobackup.app.data.PhotoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PhotoScanner(private val context: Context) {

    suspend fun scanPhotos(directories: List<String>): List<PhotoItem> = withContext(Dispatchers.IO) {
        val photos = mutableListOf<PhotoItem>()
        val contentResolver = context.contentResolver

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE
        )

        // Build selection criteria for specified directories
        val selection = if (directories.isNotEmpty()) {
            val selectionArgs = directories.map { dir ->
                when {
                    dir.equals("/DCIM/Camera", ignoreCase = true) -> "DCIM/Camera%"
                    dir.startsWith("/") -> "${dir.substring(1)}%"
                    else -> "$dir%"
                }
            }
            selectionArgs.joinToString(" OR ") { "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?" }
        } else {
            null
        }

        val selectionArgs = if (directories.isNotEmpty()) {
            directories.map { dir ->
                when {
                    dir.equals("/DCIM/Camera", ignoreCase = true) -> "DCIM/Camera%"
                    dir.startsWith("/") -> "${dir.substring(1)}%"
                    else -> "$dir%"
                }
            }.toTypedArray()
        } else null

        val sortOrder = "${MediaStore.Images.Media.DATE_TAKEN} DESC"

        contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val photo = PhotoItem(
                    id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)),
                    displayName = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)) ?: "",
                    relativePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)) ?: "",
                    absolutePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)) ?: "",
                    dateAdded = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)),
                    dateTaken = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)),
                    size = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)),
                    mimeType = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)) ?: ""
                )
                photos.add(photo)
            }
        }

        photos
    }

    fun getAvailableDirectories(): List<String> {
        val directories = mutableSetOf<String>()
        val contentResolver = context.contentResolver

        val projection = arrayOf(MediaStore.Images.Media.RELATIVE_PATH)

        contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val relativePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH))
                if (!relativePath.isNullOrEmpty()) {
                    directories.add("/${relativePath.trimEnd('/')}")
                }
            }
        }

        return directories.sorted()
    }
}

package com.photobackup.app.helpers

import android.content.Context
import android.widget.TextView
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.utils.PhotoScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class PhotoScannerManager(
    private val context: Context,
    private val photoScanner: PhotoScanner,
    private val tvPhotoCount: TextView,
    private val coroutineScope: CoroutineScope
) {
    var scannedPhotos: List<PhotoItem> = emptyList()
    fun scanPhotos(selectedDirs: List<String>, onComplete: (List<PhotoItem>) -> Unit) {
        if (selectedDirs.isEmpty()) {
            tvPhotoCount.text = "No directories selected"
            scannedPhotos = emptyList()
            onComplete(emptyList())
            return
        }
        tvPhotoCount.text = "Scanning photos..."
        coroutineScope.launch {
            try {
                val photos = photoScanner.scanPhotos(selectedDirs)
                scannedPhotos = photos
                tvPhotoCount.post { tvPhotoCount.text = "Found ${photos.size} photos" }
                onComplete(photos)
            } catch (e: Exception) {
                scannedPhotos = emptyList()
                tvPhotoCount.post { tvPhotoCount.text = "Error scanning photos: ${e.message}" }
                onComplete(emptyList())
            }
        }
    }
}


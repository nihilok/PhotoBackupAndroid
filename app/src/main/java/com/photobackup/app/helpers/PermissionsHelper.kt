package com.photobackup.app.helpers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat

class PermissionsHelper(
    private val context: Context,
    private val launcher: ActivityResultLauncher<Array<String>>,
    private val onGranted: () -> Unit
) {
    fun checkAndRequestPermissions() {
        val permissionsNeeded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val permissionsToRequest = permissionsNeeded.filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }

        if (permissionsToRequest.isEmpty()) {
            onGranted()
        } else {
            launcher.launch(permissionsNeeded)
        }
    }

    fun handlePermissionsResult(permissions: Map<String, Boolean>) {
        if (permissions.all { it.value }) {
            onGranted()
        } else {
            Toast.makeText(context, "Storage permissions are required for backup", Toast.LENGTH_LONG).show()
        }
    }
}


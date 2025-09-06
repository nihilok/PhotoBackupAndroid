package com.photobackup.app.helpers

import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.service.BackupService

class BackupServiceManager(private val context: Context, private val serviceConnection: ServiceConnection) {
    var backupService: BackupService? = null
    var isBound: Boolean = false
    private var pendingBackup: (() -> Unit)? = null

    fun bindService() {
        val intent = Intent(context, BackupService::class.java)
        context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    fun onServiceConnected(service: IBinder?) {
        val binder = service as BackupService.BackupBinder
        backupService = binder.getService()
        isBound = true
        pendingBackup?.invoke()
        pendingBackup = null
    }

    fun onServiceDisconnected() {
        backupService = null
        isBound = false
    }

    fun startBackup(nextcloudConfig: NextcloudConfig?, backupConfig: BackupConfig, scannedPhotos: List<PhotoItem>, onStarted: () -> Unit, onError: (String) -> Unit) {
        if (nextcloudConfig == null) {
            onError("Please configure Nextcloud settings")
            return
        }
        if (scannedPhotos.isEmpty()) {
            onError("No photos to backup")
            return
        }
        try {
            if (!isBound || backupService == null) {
                val intent = Intent(context, BackupService::class.java)
                try {
                    context.startService(intent)
                } catch (e: Exception) {
                    onError("Failed to start backup service: ${e.message}")
                    return
                }
                try {
                    context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
                    pendingBackup = {
                        try {
                            backupService?.startBackup(nextcloudConfig, backupConfig, scannedPhotos)
                            onStarted()
                        } catch (e: Exception) {
                            onError("Failed to start backup: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    onError("Failed to bind to backup service: ${e.message}")
                    return
                }
            } else {
                try {
                    backupService?.startBackup(nextcloudConfig, backupConfig, scannedPhotos)
                    onStarted()
                } catch (e: Exception) {
                    onError("Failed to start backup: ${e.message}")
                }
            }
        } catch (e: Exception) {
            onError("Unexpected error: ${e.message}")
        }
    }

    fun stopBackup(onStopped: () -> Unit) {
        backupService?.stopBackup()
        onStopped()
    }
}
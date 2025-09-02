package com.photobackup.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.photobackup.app.R
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.BackupProgress
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.network.NextcloudClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class BackupService : Service() {

    private val binder = BackupBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _backupProgress = MutableStateFlow(BackupProgress())
    val backupProgress: StateFlow<BackupProgress> = _backupProgress

    private var isBackupRunning = false
    private var backupJob: Job? = null

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "backup_channel"
    }

    inner class BackupBinder : Binder() {
        fun getService(): BackupService = this@BackupService
    }

    override fun onBind(intent: Intent): IBinder {
        return binder
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopBackup()
        serviceScope.cancel()
    }

    fun startBackup(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig,
        photos: List<PhotoItem>
    ) {
        if (isBackupRunning) {
            return
        }

        try {
            // Clear any previous error when starting a new backup
            _backupProgress.value = BackupProgress()

            // Start foreground service immediately with initial notification
            startForegroundService()

            isBackupRunning = true
            backupJob = serviceScope.launch {
                performBackup(nextcloudConfig, backupConfig, photos)
            }
        } catch (e: Exception) {
            isBackupRunning = false
            _backupProgress.value = BackupProgress(
                error = "Failed to start backup service: ${e.message}"
            )
        }
    }

    fun stopBackup() {
        backupJob?.cancel()
        isBackupRunning = false
        _backupProgress.value = BackupProgress()
        stopForeground(true)
    }

    private suspend fun performBackup(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig,
        photos: List<PhotoItem>
    ) {
        try {
            val client = NextcloudClient(nextcloudConfig, this@BackupService)

            // Test connection first
            if (!client.testConnection()) {
                _backupProgress.value = BackupProgress(
                    error = "Failed to connect to Nextcloud server"
                )
                return
            }

            // Update progress to show we're preparing directories
            _backupProgress.value = BackupProgress(
                currentFile = "Preparing backup directories...",
                total = photos.size
            )

            // Pre-calculate all unique target directories and create them once
            val uniqueDirectories = mutableSetOf<String>()
            uniqueDirectories.add(backupConfig.targetDirectory) // Add base directory

            photos.forEach { photo ->
                val targetPath = client.createTargetPath(
                    backupConfig.targetDirectory,
                    photo.displayName,
                    backupConfig.organizeByDate,
                    backupConfig.preserveSourceStructure,
                    photo.relativePath
                )
                uniqueDirectories.add(targetPath)
            }

            // Create all directories once at the beginning with progress updates
            val directoryList = uniqueDirectories.toList()
            directoryList.forEachIndexed { index, directory ->
                if (!isBackupRunning) {
                    return // Backup was cancelled
                }

                _backupProgress.value = BackupProgress(
                    currentFile = "Creating directory: ${directory.substringAfterLast("/")}",
                    processed = 0, // Keep at 0 during directory creation
                    total = photos.size
                )

                client.createDirectory(directory)
            }

            // Update progress to show we're starting file processing
            _backupProgress.value = BackupProgress(
                currentFile = "Starting file backup...",
                processed = 0,
                total = photos.size
            )

            var uploaded = 0
            var skipped = 0
            var failed = 0

            photos.forEachIndexed { index, photo ->
                if (!isBackupRunning) {
                    return@forEachIndexed // Backup was cancelled
                }

                try {
                    val fileName = photo.displayName
                    val localFile = File(photo.absolutePath)

                    if (!localFile.exists()) {
                        failed++
                        _backupProgress.value = _backupProgress.value.copy(
                            currentFile = fileName,
                            processed = index + 1,
                            total = photos.size,
                            uploaded = uploaded,
                            skipped = skipped,
                            failed = failed,
                            error = null // Clear any previous error
                        )
                        return@forEachIndexed
                    }

                    // Determine target path (directory already created above)
                    val targetPath = client.createTargetPath(
                        backupConfig.targetDirectory,
                        fileName,
                        backupConfig.organizeByDate,
                        backupConfig.preserveSourceStructure,
                        photo.relativePath
                    )

                    val fullRemotePath = "$targetPath/$fileName"

                    // Check if file already exists
                    val fileExists = client.fileExists(fullRemotePath)

                    if (fileExists) {
                        skipped++
                    } else {
                        // Upload the file
                        val success = client.uploadFile(localFile, fullRemotePath)

                        if (success) {
                            uploaded++
                        } else {
                            failed++
                        }
                    }

                    // Update progress - clear any previous error when making progress
                    _backupProgress.value = _backupProgress.value.copy(
                        currentFile = fileName,
                        processed = index + 1,
                        total = photos.size,
                        uploaded = uploaded,
                        skipped = skipped,
                        failed = failed,
                        error = null // Clear error when making progress
                    )

                    // Update notification
                    updateNotification(index + 1, photos.size, fileName)

                } catch (e: Exception) {
                    failed++
                    _backupProgress.value = _backupProgress.value.copy(
                        currentFile = photo.displayName,
                        processed = index + 1,
                        total = photos.size,
                        uploaded = uploaded,
                        skipped = skipped,
                        failed = failed,
                        error = e.message
                    )
                }
            }

            // Backup complete
            _backupProgress.value = _backupProgress.value.copy(
                isComplete = true,
                currentFile = "Backup completed",
                error = null // Clear any error on successful completion
            )

            showCompletionNotification(uploaded, skipped, failed)

        } catch (e: Exception) {
            _backupProgress.value = BackupProgress(
                error = "Backup failed: ${e.message}"
            )
        } finally {
            isBackupRunning = false
            stopForeground(true)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Photo Backup",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress of photo backup to Nextcloud"
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(processed: Int, total: Int, currentFile: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Backing up photos")
            .setContentText("$processed of $total - $currentFile")
            .setProgress(total, processed, false)
            .setSmallIcon(R.drawable.ic_cloud_upload)
            .setOngoing(true)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun showCompletionNotification(uploaded: Int, skipped: Int, failed: Int) {
        val message = "Uploaded: $uploaded, Skipped: $skipped, Failed: $failed"

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Backup completed")
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_cloud_done)
            .setAutoCancel(true)
            .build()

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID + 1, notification)
    }

    private fun startForegroundService() {
        try {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Photo Backup Service")
                .setContentText("Initializing backup...")
                .setSmallIcon(R.drawable.ic_cloud_upload)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()

            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            throw e
        }
    }
}

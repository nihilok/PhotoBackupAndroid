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
import com.photobackup.app.data.database.DatabaseManager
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

    // Add database manager for duplicate detection
    private lateinit var databaseManager: DatabaseManager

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
        // Initialize database manager
        databaseManager = DatabaseManager.getInstance(this)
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
        // Preserve current progress stats but mark as stopped
        _backupProgress.value = _backupProgress.value.copy(
            currentFile = "Backup stopped!",
            isComplete = true,
            error = null
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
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

            // Update progress to show we're checking for duplicates
            _backupProgress.value = BackupProgress(
                currentFile = "Checking for already uploaded files...",
                total = photos.size
            )

            // Debug: Check database stats before filtering
            val dbStats = databaseManager.getDatabaseStats()
            android.util.Log.d("BackupService", "Database stats before filtering: $dbStats")

            // Debug: Test SharedPreferences functionality
            val sharedPrefsTest = databaseManager.testSharedPreferences()
            android.util.Log.d("BackupService", sharedPrefsTest)

            // Debug: Dump entire database contents
            val dbDump = databaseManager.debugDumpDatabase()
            android.util.Log.d("BackupService", dbDump)

            // Debug: Check what's in the database for this config
            val uploadedFiles = databaseManager.getUploadedFilesForConfig(nextcloudConfig, backupConfig)
            android.util.Log.d("BackupService", "Files already in database for this config: ${uploadedFiles.size}")
            uploadedFiles.take(3).forEach { file ->
                android.util.Log.d("BackupService", "  Database has: ${file.substringAfterLast("/")}")
            }

            // Filter out files that have already been uploaded with this configuration
            val filesToUpload = databaseManager.filterAlreadyUploadedFiles(
                photos.map { it.absolutePath },
                nextcloudConfig,
                backupConfig
            )

            val alreadyUploadedCount = photos.size - filesToUpload.size
            val photosToUpload = photos.filter { it.absolutePath in filesToUpload }

            android.util.Log.d("BackupService",
                "Total photos: ${photos.size}, Already uploaded: $alreadyUploadedCount, To upload: ${photosToUpload.size}")

            // Debug: Show first few files that will be uploaded vs skipped
            android.util.Log.d("BackupService", "First few files to upload:")
            photosToUpload.take(3).forEach { photo ->
                android.util.Log.d("BackupService", "  Will upload: ${photo.displayName}")
            }

            // Show skipped files for debugging
            val skippedFiles = photos.filter { it.absolutePath !in filesToUpload }
            android.util.Log.d("BackupService", "First few files skipped by database:")
            skippedFiles.take(3).forEach { photo ->
                android.util.Log.d("BackupService", "  Skipped: ${photo.displayName}")
            }

            // Update progress to show filtering results - fix the total to be original photo count
            _backupProgress.value = BackupProgress(
                currentFile = "Found ${photosToUpload.size} new files to upload",
                processed = 0,
                total = photos.size, // Keep original total for progress calculation
                skipped = alreadyUploadedCount
            )

            if (photosToUpload.isEmpty()) {
                _backupProgress.value = BackupProgress(
                    currentFile = "All files already uploaded",
                    processed = photos.size,
                    total = photos.size,
                    skipped = alreadyUploadedCount,
                    isComplete = true
                )
                return
            }

            // Pre-calculate all unique target directories and create them once
            val uniqueDirectories = mutableSetOf<String>()
            uniqueDirectories.add(backupConfig.targetDirectory) // Add base directory

            photosToUpload.forEach { photo ->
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
                // Check for cancellation before each directory creation
                currentCoroutineContext().ensureActive()
                
                if (!isBackupRunning) {
                    return // Backup was cancelled
                }

                _backupProgress.value = BackupProgress(
                    currentFile = "Creating directory: ${directory.substringAfterLast("/")}",
                    processed = 0, // Keep at 0 during directory creation
                    total = photosToUpload.size,
                    skipped = alreadyUploadedCount
                )

                client.createDirectory(directory)
            }

            // Update progress to show we're starting file processing
            _backupProgress.value = BackupProgress(
                currentFile = "Starting file backup...",
                processed = 0,
                total = photosToUpload.size,
                skipped = alreadyUploadedCount
            )

            var uploaded = 0
            var skipped = alreadyUploadedCount // Start with database-skipped files
            var failed = 0
            val successfulUploads = mutableListOf<String>()

            photosToUpload.forEachIndexed { index, photo ->
                // Check for cancellation before each file
                currentCoroutineContext().ensureActive()
                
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
                            total = photosToUpload.size,
                            uploaded = uploaded,
                            skipped = skipped,
                            failed = failed,
                            error = null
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

                    // Check if file already exists on server (for files not in our database)
                    val fileExists = client.fileExists(fullRemotePath)

                    if (fileExists) {
                        // File exists on server but wasn't in our database - mark it as uploaded immediately
                        skipped++
                        successfulUploads.add(photo.absolutePath)
                        // Mark in database immediately to persist even if backup is cancelled
                        databaseManager.markFileAsUploaded(photo.absolutePath, nextcloudConfig, backupConfig)
                        android.util.Log.d("BackupService", "File already exists on server, marked in database: $fileName")
                    } else {
                        // File doesn't exist, upload it
                        val success = client.uploadFile(localFile, fullRemotePath)

                        if (success) {
                            uploaded++
                            successfulUploads.add(photo.absolutePath)
                            // Mark in database immediately to persist even if backup is cancelled
                            databaseManager.markFileAsUploaded(photo.absolutePath, nextcloudConfig, backupConfig)
                            android.util.Log.d("BackupService", "Successfully uploaded and marked in database: $fileName")
                        } else {
                            failed++
                            android.util.Log.e("BackupService", "Failed to upload: $fileName")
                        }
                    }

                    // Update progress
                    _backupProgress.value = _backupProgress.value.copy(
                        currentFile = fileName,
                        processed = index + 1,
                        total = photosToUpload.size,
                        uploaded = uploaded,
                        skipped = skipped,
                        failed = failed,
                        error = null
                    )

                    // Update notification
                    updateNotification(index + 1, photosToUpload.size, fileName)

                } catch (e: Exception) {
                    failed++
                    android.util.Log.e("BackupService", "Exception uploading ${photo.displayName}", e)
                    _backupProgress.value = _backupProgress.value.copy(
                        currentFile = photo.displayName,
                        processed = index + 1,
                        total = photosToUpload.size,
                        uploaded = uploaded,
                        skipped = skipped,
                        failed = failed,
                        error = e.message
                    )
                }
            }

            // Mark successful uploads in database
            if (successfulUploads.isNotEmpty()) {
                databaseManager.markFilesAsUploaded(
                    successfulUploads,
                    nextcloudConfig,
                    backupConfig
                )
                android.util.Log.d("BackupService", "Marked ${successfulUploads.size} files as uploaded in database")
            }

            // Backup complete
            _backupProgress.value = _backupProgress.value.copy(
                isComplete = true,
                currentFile = "Backup completed",
                error = null
            )

            showCompletionNotification(uploaded, skipped, failed)

        } catch (e: CancellationException) {
            // Handle cancellation gracefully - this is expected when user stops backup
            android.util.Log.d("BackupService", "Backup was cancelled by user")
            // Preserve current progress stats but mark as stopped
            _backupProgress.value = _backupProgress.value.copy(
                currentFile = "Backup stopped!",
                isComplete = true,
                error = null
            )
            // Re-throw to ensure proper coroutine cancellation
            throw e
        } catch (e: Exception) {
            android.util.Log.e("BackupService", "Backup failed with exception: ${e.message}", e)
            _backupProgress.value = BackupProgress(
                error = "Backup failed: ${e.message}"
            )
        } finally {
            isBackupRunning = false
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (e: Exception) {
                android.util.Log.w("BackupService", "Error stopping foreground service: ${e.message}")
            }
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
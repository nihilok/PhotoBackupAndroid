package com.photobackup.app.data.database

import android.content.Context
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig

class DatabaseManager private constructor(context: Context) {
    // Use the new SQLite database instead of the slow JSON-based one
    private val database = SqliteDatabase.getInstance(context)

    companion object {
        @Volatile
        private var INSTANCE: DatabaseManager? = null

        fun getInstance(context: Context): DatabaseManager {
            return INSTANCE ?: synchronized(this) {
                val instance = DatabaseManager(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    /**
     * Check if a file has already been uploaded with the given configuration
     */
    suspend fun isFileAlreadyUploaded(
        sourceFile: String,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): Boolean {
        return database.isFileUploaded(sourceFile, nextcloudConfig, backupConfig)
    }

    /**
     * Mark a file as uploaded with the given configuration
     */
    suspend fun markFileAsUploaded(
        sourceFile: String,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) {
        database.markFileAsUploaded(sourceFile, nextcloudConfig, backupConfig)
    }

    /**
     * Mark multiple files as uploaded with the given configuration
     */
    suspend fun markFilesAsUploaded(
        sourceFiles: List<String>,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) {
        database.markFilesAsUploaded(sourceFiles, nextcloudConfig, backupConfig)
    }

    /**
     * Get all files that have been uploaded with the given configuration
     */
    suspend fun getUploadedFilesForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): List<String> {
        return database.getUploadedFilesForConfig(nextcloudConfig, backupConfig)
    }

    /**
     * Remove upload record for a file (useful when file is deleted or re-uploaded)
     */
    suspend fun removeUploadRecord(sourceFile: String) {
        database.removeUploadRecord(sourceFile)
    }

    /**
     * Get the count of uploaded files for a given configuration
     */
    suspend fun getUploadCountForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): Int {
        return database.getUploadCountForConfig(nextcloudConfig, backupConfig)
    }

    /**
     * Filter out files that have already been uploaded
     */
    suspend fun filterAlreadyUploadedFiles(
        files: List<String>,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): List<String> {
        return database.filterAlreadyUploadedFiles(files, nextcloudConfig, backupConfig)
    }

    /**
     * Clear all upload records (useful for reset/debugging)
     */
    suspend fun clearAllUploadRecords() {
        database.clearAllUploadRecords()
    }

    /**
     * Clear upload records for a specific configuration
     */
    suspend fun clearUploadRecordsForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) {
        database.clearUploadRecordsForConfig(nextcloudConfig, backupConfig)
    }

    /**
     * Clean up records for files that no longer exist
     */
    suspend fun cleanupDeletedFiles(existingFiles: Set<String>) {
        database.cleanupDeletedFiles(existingFiles)
    }

    /**
     * Get database statistics for debugging
     */
    suspend fun getDatabaseStats(): String {
        val (configCount, backupConfigCount, uploadCount) = database.getDatabaseStats()
        return "Configs: $configCount, Backup Configs: $backupConfigCount, Uploads: $uploadCount"
    }

    /**
     * Debug method to dump database contents
     */
    suspend fun debugDumpDatabase(): String {
        return database.debugDumpDatabase()
    }

    /**
     * Test SharedPreferences functionality
     */
    suspend fun testSharedPreferences(): String {
        return database.testSharedPreferences()
    }
}
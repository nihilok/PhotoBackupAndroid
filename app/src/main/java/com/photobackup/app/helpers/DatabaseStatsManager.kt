package com.photobackup.app.helpers

import android.widget.TextView
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.data.database.DatabaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class DatabaseStatsManager(
    private val tvDatabaseStats: TextView,
    private val databaseManager: DatabaseManager,
    private val coroutineScope: CoroutineScope
) {
    fun loadDatabaseStats(nextcloudConfig: NextcloudConfig?, backupConfig: BackupConfig) {
        coroutineScope.launch {
            try {
                val generalStats = databaseManager.getDatabaseStats()
                val currentConfigCount = if (nextcloudConfig != null) {
                    databaseManager.getUploadCountForConfig(nextcloudConfig, backupConfig)
                } else {
                    0
                }
                val uploadCount = generalStats.substringAfter("Uploads: ").toIntOrNull() ?: 0
                val statsText = "Upload records: $uploadCount (current config: $currentConfigCount)"
                tvDatabaseStats.post { tvDatabaseStats.text = statsText }
            } catch (e: Exception) {
                tvDatabaseStats.post { tvDatabaseStats.text = "Error loading stats: ${e.message}" }
            }
        }
    }
}


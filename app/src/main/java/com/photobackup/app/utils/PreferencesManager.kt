package com.photobackup.app.utils

import android.content.Context
import android.content.SharedPreferences
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig

class PreferencesManager(context: Context) {

    private val preferences: SharedPreferences = context.getSharedPreferences(
        "photobackup_prefs",
        Context.MODE_PRIVATE
    )

    fun saveNextcloudConfig(config: NextcloudConfig) {
        preferences.edit().apply {
            putString("server_url", config.serverUrl)
            putString("username", config.username)
            putString("password", config.password)
            apply()
        }
    }

    fun getNextcloudConfig(): NextcloudConfig? {
        val serverUrl = preferences.getString("server_url", "") ?: ""
        val username = preferences.getString("username", "") ?: ""
        val password = preferences.getString("password", "") ?: ""

        return if (serverUrl.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty()) {
            NextcloudConfig(serverUrl, username, password)
        } else {
            null
        }
    }

    fun saveBackupConfig(config: BackupConfig) {
        preferences.edit().apply {
            putStringSet("source_directories", config.sourceDirectories.toSet())
            putString("target_directory", config.targetDirectory)
            putBoolean("organize_by_date", config.organizeByDate)
            putBoolean("preserve_source_structure", config.preserveSourceStructure)
            apply()
        }
    }

    fun getBackupConfig(): BackupConfig {
        val sourceDirectories = preferences.getStringSet("source_directories", setOf("/DCIM/Camera"))?.toList()
            ?: listOf("/DCIM/Camera")
        val targetDirectory = preferences.getString("target_directory", "/Photos/Backup") ?: "/Photos/Backup"
        val organizeByDate = preferences.getBoolean("organize_by_date", false)
        val preserveSourceStructure = preferences.getBoolean("preserve_source_structure", false)

        return BackupConfig(sourceDirectories, targetDirectory, organizeByDate, preserveSourceStructure)
    }

    fun clearAllSettings() {
        preferences.edit().clear().apply()
    }
}

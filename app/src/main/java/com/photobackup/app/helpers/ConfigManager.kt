package com.photobackup.app.helpers

import android.widget.EditText
import android.widget.CheckBox
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.utils.PreferencesManager

class ConfigManager(
    private val etServerUrl: EditText,
    private val etUsername: EditText,
    private val etPassword: EditText,
    private val etTargetDirectory: EditText,
    private val cbOrganizeByDate: CheckBox,
    private val cbPreserveSourceStructure: CheckBox,
    private val cbDcimCamera: CheckBox,
    private val cbPictures: CheckBox,
    private val cbDownloads: CheckBox,
    private val cbScreenshots: CheckBox,
    private val customDirectories: MutableSet<String>,
    private val preferencesManager: PreferencesManager
) {
    fun getCurrentNextcloudConfig(): NextcloudConfig? {
        val serverUrl = etServerUrl.text.toString().trim()
        val username = etUsername.text.toString().trim()
        val password = etPassword.text.toString().trim()
        return if (serverUrl.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty()) {
            NextcloudConfig(serverUrl, username, password)
        } else {
            null
        }
    }
    fun getCurrentBackupConfig(): BackupConfig {
        return BackupConfig(
            sourceDirectories = getSelectedDirectories(),
            targetDirectory = etTargetDirectory.text.toString().trim().ifEmpty { "/Photos/Backup" },
            organizeByDate = cbOrganizeByDate.isChecked,
            preserveSourceStructure = cbPreserveSourceStructure.isChecked
        )
    }
    fun getSelectedDirectories(): List<String> {
        val selectedDirs = mutableListOf<String>()
        if (cbDcimCamera.isChecked) selectedDirs.add("/DCIM/Camera")
        if (cbPictures.isChecked) selectedDirs.add("/Pictures")
        if (cbDownloads.isChecked) selectedDirs.add("/Download")
        if (cbScreenshots.isChecked) selectedDirs.add("/Screenshots")
        selectedDirs.addAll(customDirectories)
        return selectedDirs
    }
    fun saveConfiguration() {
        val nextcloudConfig = getCurrentNextcloudConfig()
        val backupConfig = getCurrentBackupConfig()
        if (nextcloudConfig != null) {
            preferencesManager.saveNextcloudConfig(nextcloudConfig)
        }
        preferencesManager.saveBackupConfig(backupConfig)
    }
}


package com.photobackup.app.helpers

import android.view.View
import android.widget.Button
import android.widget.LinearLayout

class UIController(
    private val btnStartBackup: Button,
    private val btnStopBackup: Button,
    private val layoutBackupControls: LinearLayout,
    private val layoutBackupConfiguration: View,
    private val layoutNextcloudConfiguration: View
) {
    fun showBackupStarted() {
        btnStartBackup.visibility = View.GONE
        layoutBackupControls.visibility = View.VISIBLE
        layoutBackupConfiguration.visibility = View.GONE
        layoutNextcloudConfiguration.visibility = View.GONE
    }
    fun showBackupStopped() {
        btnStartBackup.visibility = View.VISIBLE
        layoutBackupControls.visibility = View.GONE
        layoutBackupConfiguration.visibility = View.VISIBLE
        layoutNextcloudConfiguration.visibility = View.VISIBLE
    }
}


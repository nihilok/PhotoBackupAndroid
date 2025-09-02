package com.photobackup.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.databinding.ActivityMainBinding
import com.photobackup.app.service.BackupService
import com.photobackup.app.utils.PhotoScanner
import com.photobackup.app.utils.PreferencesManager
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var photoScanner: PhotoScanner
    private lateinit var preferencesManager: PreferencesManager

    private var backupService: BackupService? = null
    private var isBound = false

    private var scannedPhotos: List<PhotoItem> = emptyList()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as BackupService.BackupBinder
            backupService = binder.getService()
            isBound = true
            observeBackupProgress()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            backupService = null
            isBound = false
        }
    }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.all { it.value }) {
            loadPhotos()
        } else {
            Toast.makeText(this, "Storage permissions are required for backup", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        photoScanner = PhotoScanner(this)
        preferencesManager = PreferencesManager(this)

        setupUI()
        bindBackupService()
        loadSavedConfig()
        checkPermissionsAndLoadPhotos()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
    }

    private fun setupUI() {
        // Configuration saving
        binding.btnSaveConfig.setOnClickListener {
            saveConfiguration()
        }

        // Connection testing
        binding.btnTestConnection.setOnClickListener {
            testNextcloudConnection()
        }

        // Backup actions
        binding.btnStartBackup.setOnClickListener {
            startBackup()
        }

        binding.btnStopBackup.setOnClickListener {
            stopBackup()
        }

        // Directory selection
        binding.cbDcimCamera.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
        }
        binding.cbPictures.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
        }
        binding.cbDownloads.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
        }
        binding.cbScreenshots.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
        }
    }

    private fun bindBackupService() {
        val intent = Intent(this, BackupService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun loadSavedConfig() {
        val nextcloudConfig = preferencesManager.getNextcloudConfig()
        if (nextcloudConfig != null) {
            binding.etServerUrl.setText(nextcloudConfig.serverUrl)
            binding.etUsername.setText(nextcloudConfig.username)
            binding.etPassword.setText(nextcloudConfig.password)
        }

        val backupConfig = preferencesManager.getBackupConfig()
        binding.etTargetDirectory.setText(backupConfig.targetDirectory)
        binding.cbOrganizeByDate.isChecked = backupConfig.organizeByDate

        // Restore directory selections
        binding.cbDcimCamera.isChecked = backupConfig.sourceDirectories.contains("/DCIM/Camera")
        binding.cbPictures.isChecked = backupConfig.sourceDirectories.contains("/Pictures")
        binding.cbDownloads.isChecked = backupConfig.sourceDirectories.contains("/Download")
        binding.cbScreenshots.isChecked = backupConfig.sourceDirectories.contains("/Screenshots")
    }

    private fun checkPermissionsAndLoadPhotos() {
        val permissionsNeeded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val permissionsToRequest = permissionsNeeded.filter { permission ->
            ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED
        }

        if (permissionsToRequest.isEmpty()) {
            loadPhotos()
        } else {
            requestPermissionsLauncher.launch(permissionsNeeded)
        }
    }

    private fun updateSelectedDirectories() {
        if (scannedPhotos.isNotEmpty()) {
            loadPhotos() // Reload photos when directory selection changes
        }
    }

    private fun testNextcloudConnection() {
        val config = getCurrentNextcloudConfig()
        if (config == null) {
            return
        }

        binding.btnTestConnection.isEnabled = false
        binding.tvConnectionStatus.text = "Testing connection..."

        lifecycleScope.launch {
            try {
                val client = com.photobackup.app.network.NextcloudClient(config, this@MainActivity)
                val success = client.testConnection()

                binding.tvConnectionStatus.text = if (success) {
                    binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_green_dark))
                    "✓ Connection successful!"
                } else {
                    binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
                    "✗ Connection failed"
                }
            } catch (e: Exception) {
                binding.tvConnectionStatus.text = "✗ Error: ${e.message}"
                binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
            } finally {
                binding.btnTestConnection.isEnabled = true
            }
        }
    }

    private fun saveConfiguration() {
        val nextcloudConfig = getCurrentNextcloudConfig()
        val backupConfig = getCurrentBackupConfig()

        if (nextcloudConfig != null) {
            preferencesManager.saveNextcloudConfig(nextcloudConfig)
        }

        preferencesManager.saveBackupConfig(backupConfig)

        Toast.makeText(this, "Configuration saved", Toast.LENGTH_SHORT).show()
    }

    private fun loadPhotos() {
        val selectedDirs = getSelectedDirectories()
        if (selectedDirs.isEmpty()) {
            binding.tvPhotoCount.text = "No directories selected"
            scannedPhotos = emptyList()
            return
        }

        binding.tvPhotoCount.text = "Scanning photos..."

        lifecycleScope.launch {
            try {
                val photos = photoScanner.scanPhotos(selectedDirs)

                runOnUiThread {
                    scannedPhotos = photos
                    binding.tvPhotoCount.text = "Found ${photos.size} photos"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    binding.tvPhotoCount.text = "Error scanning photos: ${e.message}"
                    scannedPhotos = emptyList()
                }
            }
        }
    }

    private fun startBackup() {
        val nextcloudConfig = getCurrentNextcloudConfig()
        val backupConfig = getCurrentBackupConfig()

        if (nextcloudConfig == null) {
            Toast.makeText(this, "Please configure Nextcloud settings", Toast.LENGTH_SHORT).show()
            return
        }

        if (scannedPhotos.isEmpty()) {
            Toast.makeText(this, "No photos to backup", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            if (!isBound || backupService == null) {
                val intent = Intent(this, BackupService::class.java)

                // Try starting the service first
                val startResult = try {
                    startService(intent)
                    true
                } catch (e: Exception) {
                    Toast.makeText(this, "Failed to start backup service: ${e.message}", Toast.LENGTH_LONG).show()
                    false
                }

                if (!startResult) {
                    return
                }

                // Now try binding to the service
                val bindResult = try {
                    bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
                } catch (e: Exception) {
                    Toast.makeText(this, "Failed to bind to backup service: ${e.message}", Toast.LENGTH_LONG).show()
                    false
                }

                if (!bindResult) {
                    return
                }

                // Wait a moment for service to bind, then start backup
                binding.btnStartBackup.postDelayed({
                    if (isBound && backupService != null) {
                        try {
                            backupService?.startBackup(nextcloudConfig, backupConfig, scannedPhotos)
                            binding.btnStartBackup.isEnabled = false
                            binding.btnStopBackup.isEnabled = true
                            Toast.makeText(this, "Backup started", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(this, "Failed to start backup: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        Toast.makeText(this, "Service binding failed - check permissions", Toast.LENGTH_LONG).show()
                    }
                }, 1000)
            } else {
                try {
                    backupService?.startBackup(nextcloudConfig, backupConfig, scannedPhotos)
                    binding.btnStartBackup.isEnabled = false
                    binding.btnStopBackup.isEnabled = true
                    Toast.makeText(this, "Backup started", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Failed to start backup: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Unexpected error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopBackup() {
        backupService?.stopBackup()
        binding.btnStartBackup.isEnabled = true
        binding.btnStopBackup.isEnabled = false
        binding.tvBackupProgress.text = "Backup stopped"
        binding.progressBarBackup.progress = 0
    }

    private fun observeBackupProgress() {
        lifecycleScope.launch {
            backupService?.backupProgress?.collect { progress ->
                runOnUiThread {
                    if (progress.total > 0) {
                        val percentage = (progress.processed * 100) / progress.total
                        binding.progressBarBackup.progress = percentage
                        binding.tvBackupProgress.text =
                            "Processing: ${progress.currentFile}\n" +
                            "${progress.processed}/${progress.total} - " +
                            "Uploaded: ${progress.uploaded}, Skipped: ${progress.skipped}, Failed: ${progress.failed}"
                    }

                    if (progress.isComplete) {
                        binding.btnStartBackup.isEnabled = true
                        binding.btnStopBackup.isEnabled = false
                        binding.tvBackupProgress.text = "Backup completed!\n" +
                            "Uploaded: ${progress.uploaded}, Skipped: ${progress.skipped}, Failed: ${progress.failed}"
                    }

                    if (progress.error != null) {
                        binding.btnStartBackup.isEnabled = true
                        binding.btnStopBackup.isEnabled = false
                        binding.tvBackupProgress.text = "Error: ${progress.error}"
                    }
                }
            }
        }
    }

    private fun getCurrentNextcloudConfig(): NextcloudConfig? {
        val serverUrl = binding.etServerUrl.text.toString().trim()
        val username = binding.etUsername.text.toString().trim()
        val password = binding.etPassword.text.toString().trim()

        return if (serverUrl.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty()) {
            NextcloudConfig(serverUrl, username, password)
        } else {
            null
        }
    }

    private fun getCurrentBackupConfig(): BackupConfig {
        return BackupConfig(
            sourceDirectories = getSelectedDirectories(),
            targetDirectory = binding.etTargetDirectory.text.toString().trim().ifEmpty { "/Photos/Backup" },
            organizeByDate = binding.cbOrganizeByDate.isChecked
        )
    }

    private fun getSelectedDirectories(): List<String> {
        val selectedDirs = mutableListOf<String>()

        if (binding.cbDcimCamera.isChecked) selectedDirs.add("/DCIM/Camera")
        if (binding.cbPictures.isChecked) selectedDirs.add("/Pictures")
        if (binding.cbDownloads.isChecked) selectedDirs.add("/Download")
        if (binding.cbScreenshots.isChecked) selectedDirs.add("/Screenshots")

        return selectedDirs
    }
}

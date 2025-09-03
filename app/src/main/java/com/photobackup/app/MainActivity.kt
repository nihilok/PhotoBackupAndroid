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
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.data.database.DatabaseManager
import com.photobackup.app.databinding.ActivityMainBinding
import com.photobackup.app.service.BackupService
import com.photobackup.app.utils.PhotoScanner
import com.photobackup.app.utils.PreferencesManager
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var photoScanner: PhotoScanner
    private lateinit var preferencesManager: PreferencesManager
    private lateinit var databaseManager: DatabaseManager

    // View references from included layouts
    private lateinit var btnStartBackup: Button
    private lateinit var btnStopBackup: Button
    private lateinit var layoutBackupControls: LinearLayout
    private lateinit var layoutBackupConfiguration: View
    private lateinit var layoutNextcloudConfiguration: View
    private lateinit var btnTestConnection: Button
    private lateinit var btnSaveConfig: Button
    private lateinit var btnClearDatabase: Button
    private lateinit var btnClearCurrentConfig: Button
    private lateinit var etServerUrl: EditText
    private lateinit var etUsername: EditText
    private lateinit var etPassword: EditText
    private lateinit var etTargetDirectory: EditText
    private lateinit var cbOrganizeByDate: CheckBox
    private lateinit var cbPreserveSourceStructure: CheckBox
    private lateinit var cbDcimCamera: CheckBox
    private lateinit var cbPictures: CheckBox
    private lateinit var cbDownloads: CheckBox
    private lateinit var cbScreenshots: CheckBox
    private lateinit var tvPhotoCount: TextView
    private lateinit var tvConnectionStatus: TextView
    private lateinit var tvBackupProgress: TextView
    private lateinit var progressBarBackup: ProgressBar
    private lateinit var tvDatabaseStats: TextView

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
        databaseManager = DatabaseManager.getInstance(this)

        initializeViews()
        setupUI()
        bindBackupService()
        loadSavedConfig()
        checkPermissionsAndLoadPhotos()
        loadDatabaseStats()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
    }

    private fun initializeViews() {
        // Initialize views from included layouts
        btnStartBackup = findViewById(R.id.btnStartBackup)
        btnStopBackup = findViewById(R.id.btnStopBackup)
        layoutBackupControls = findViewById(R.id.layoutBackupControls)
        layoutBackupConfiguration = findViewById(R.id.layoutBackupConfiguration)
        layoutNextcloudConfiguration = findViewById(R.id.layoutNextcloudConfiguration)
        btnTestConnection = findViewById(R.id.btnTestConnection)
        btnSaveConfig = findViewById(R.id.btnSaveConfig)
        btnClearDatabase = findViewById(R.id.btnClearDatabase)
        btnClearCurrentConfig = findViewById(R.id.btnClearCurrentConfig)
        etServerUrl = findViewById(R.id.etServerUrl)
        etUsername = findViewById(R.id.etUsername)
        etPassword = findViewById(R.id.etPassword)
        etTargetDirectory = findViewById(R.id.etTargetDirectory)
        cbOrganizeByDate = findViewById(R.id.cbOrganizeByDate)
        cbPreserveSourceStructure = findViewById(R.id.cbPreserveSourceStructure)
        cbDcimCamera = findViewById(R.id.cbDcimCamera)
        cbPictures = findViewById(R.id.cbPictures)
        cbDownloads = findViewById(R.id.cbDownloads)
        cbScreenshots = findViewById(R.id.cbScreenshots)
        tvPhotoCount = findViewById(R.id.tvPhotoCount)
        tvConnectionStatus = findViewById(R.id.tvConnectionStatus)
        tvBackupProgress = findViewById(R.id.tvBackupProgress)
        progressBarBackup = findViewById(R.id.progressBarBackup)
        tvDatabaseStats = findViewById(R.id.tvDatabaseStats)
    }

    private fun setupUI() {
        // Show single button initially
        btnStartBackup.visibility = View.VISIBLE
        layoutBackupControls.visibility = View.GONE

        // Configuration saving
        btnSaveConfig.setOnClickListener {
            saveConfiguration()
        }

        // Connection testing
        btnTestConnection.setOnClickListener {
            testNextcloudConnection()
        }

        // Backup actions
        btnStartBackup.setOnClickListener {
            startBackup()
        }

        btnStopBackup.setOnClickListener {
            stopBackup()
        }

        // Clear database action
        btnClearDatabase.setOnClickListener {
            showClearDatabaseConfirmation()
        }

        // Clear current config action
        btnClearCurrentConfig.setOnClickListener {
            showClearCurrentConfigConfirmation()
        }

        // Directory selection
        cbDcimCamera.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats() // Update stats when config changes
        }
        cbPictures.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats() // Update stats when config changes
        }
        cbDownloads.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats() // Update stats when config changes
        }
        cbScreenshots.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats() // Update stats when config changes
        }

        // Mutual exclusivity between organize by date and preserve source structure
        cbOrganizeByDate.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                cbPreserveSourceStructure.isChecked = false
            }
            loadDatabaseStats() // Update stats when config changes
        }

        cbPreserveSourceStructure.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                cbOrganizeByDate.isChecked = false
            }
            loadDatabaseStats() // Update stats when config changes
        }
    }

    private fun bindBackupService() {
        val intent = Intent(this, BackupService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun loadSavedConfig() {
        val nextcloudConfig = preferencesManager.getNextcloudConfig()
        if (nextcloudConfig != null) {
            etServerUrl.setText(nextcloudConfig.serverUrl)
            etUsername.setText(nextcloudConfig.username)
            etPassword.setText(nextcloudConfig.password)
        }

        val backupConfig = preferencesManager.getBackupConfig()
        etTargetDirectory.setText(backupConfig.targetDirectory)
        cbOrganizeByDate.isChecked = backupConfig.organizeByDate
        cbPreserveSourceStructure.isChecked = backupConfig.preserveSourceStructure

        // Restore directory selections
        cbDcimCamera.isChecked = backupConfig.sourceDirectories.contains("/DCIM/Camera")
        cbPictures.isChecked = backupConfig.sourceDirectories.contains("/Pictures")
        cbDownloads.isChecked = backupConfig.sourceDirectories.contains("/Download")
        cbScreenshots.isChecked = backupConfig.sourceDirectories.contains("/Screenshots")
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
        loadPhotos() // Always reload photos when directory selection changes
    }

    private fun testNextcloudConnection() {
        val config = getCurrentNextcloudConfig()
        if (config == null) {
            return
        }

        btnTestConnection.isEnabled = false
        tvConnectionStatus.text = "Testing connection..."

        lifecycleScope.launch {
            try {
                val client = com.photobackup.app.network.NextcloudClient(config, this@MainActivity)
                val success = client.testConnection()

                tvConnectionStatus.text = if (success) {
                    tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_green_dark))
                    "✓ Connection successful!"
                } else {
                    tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
                    "✗ Connection failed"
                }
            } catch (e: Exception) {
                tvConnectionStatus.text = "✗ Error: ${e.message}"
                tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
            } finally {
                btnTestConnection.isEnabled = true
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
            tvPhotoCount.text = "No directories selected"
            scannedPhotos = emptyList()
            return
        }

        tvPhotoCount.text = "Scanning photos..."

        lifecycleScope.launch {
            try {
                val photos = photoScanner.scanPhotos(selectedDirs)

                runOnUiThread {
                    scannedPhotos = photos
                    tvPhotoCount.text = "Found ${photos.size} photos"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvPhotoCount.text = "Error scanning photos: ${e.message}"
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
                btnStartBackup.postDelayed({
                    if (isBound && backupService != null) {
                        try {
                            backupService?.startBackup(nextcloudConfig, backupConfig, scannedPhotos)
                            // When backup starts - hide configuration panels and show controls
                            btnStartBackup.visibility = View.GONE
                            layoutBackupControls.visibility = View.VISIBLE
                            layoutBackupConfiguration.visibility = View.GONE
                            layoutNextcloudConfiguration.visibility = View.GONE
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
                    // When backup starts - hide configuration panels and show controls
                    btnStartBackup.visibility = View.GONE
                    layoutBackupControls.visibility = View.VISIBLE
                    layoutBackupConfiguration.visibility = View.GONE
                    layoutNextcloudConfiguration.visibility = View.GONE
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
        // When backup stops - show configuration panels and hide controls
        btnStartBackup.visibility = View.VISIBLE
        layoutBackupControls.visibility = View.GONE
        layoutBackupConfiguration.visibility = View.VISIBLE
        layoutNextcloudConfiguration.visibility = View.VISIBLE
        tvBackupProgress.text = "Backup stopped"
        progressBarBackup.progress = 0
    }

    private fun observeBackupProgress() {
        lifecycleScope.launch {
            backupService?.backupProgress?.collect { progress ->
                runOnUiThread {
                    if (progress.total > 0) {
                        val percentage = (progress.processed * 100) / progress.total
                        progressBarBackup.progress = percentage
                        tvBackupProgress.text =
                            "Processing: ${progress.currentFile}\n" +
                            "${progress.processed}/${progress.total} - " +
                            "Uploaded: ${progress.uploaded}, Skipped: ${progress.skipped}, Failed: ${progress.failed}"
                    }

                    if (progress.isComplete) {
                        // When backup completes - show configuration panels and hide controls
                        btnStartBackup.visibility = View.VISIBLE
                        layoutBackupControls.visibility = View.GONE
                        layoutBackupConfiguration.visibility = View.VISIBLE
                        layoutNextcloudConfiguration.visibility = View.VISIBLE
                        tvBackupProgress.text = "Backup completed!\n" +
                            "Uploaded: ${progress.uploaded}, Skipped: ${progress.skipped}, Failed: ${progress.failed}"
                    }

                    if (progress.error != null) {
                        // When backup stops due to error - show configuration panels and hide controls
                        btnStartBackup.visibility = View.VISIBLE
                        layoutBackupControls.visibility = View.GONE
                        layoutBackupConfiguration.visibility = View.VISIBLE
                        layoutNextcloudConfiguration.visibility = View.VISIBLE
                        tvBackupProgress.text = "Error: ${progress.error}"
                    }
                }
            }
        }
    }

    private fun getCurrentNextcloudConfig(): NextcloudConfig? {
        val serverUrl = etServerUrl.text.toString().trim()
        val username = etUsername.text.toString().trim()
        val password = etPassword.text.toString().trim()

        return if (serverUrl.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty()) {
            NextcloudConfig(serverUrl, username, password)
        } else {
            null
        }
    }

    private fun getCurrentBackupConfig(): BackupConfig {
        return BackupConfig(
            sourceDirectories = getSelectedDirectories(),
            targetDirectory = etTargetDirectory.text.toString().trim().ifEmpty { "/Photos/Backup" },
            organizeByDate = cbOrganizeByDate.isChecked,
            preserveSourceStructure = cbPreserveSourceStructure.isChecked
        )
    }

    private fun getSelectedDirectories(): List<String> {
        val selectedDirs = mutableListOf<String>()

        if (cbDcimCamera.isChecked) selectedDirs.add("/DCIM/Camera")
        if (cbPictures.isChecked) selectedDirs.add("/Pictures")
        if (cbDownloads.isChecked) selectedDirs.add("/Download")
        if (cbScreenshots.isChecked) selectedDirs.add("/Screenshots")

        return selectedDirs
    }

    private fun showClearDatabaseConfirmation() {
        AlertDialog.Builder(this)
            .setTitle("Clear Database")
            .setMessage("Are you sure you want to clear the database? This action cannot be undone.")
            .setPositiveButton("Yes") { dialog, which ->
                clearDatabase()
            }
            .setNegativeButton("No", null)
            .show()
    }

    private fun clearDatabase() {
        lifecycleScope.launch {
            try {
                databaseManager.clearAllUploadRecords()
                Toast.makeText(this@MainActivity, "Database cleared successfully", Toast.LENGTH_SHORT).show()
                loadDatabaseStats() // Refresh stats after clearing
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Error clearing database: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showClearCurrentConfigConfirmation() {
        val nextcloudConfig = getCurrentNextcloudConfig()
        if (nextcloudConfig == null) {
            Toast.makeText(this, "No current configuration to clear", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Clear Current Config Records")
            .setMessage("Are you sure you want to clear upload records for the current configuration? This will cause photos to be re-uploaded with these settings.")
            .setPositiveButton("Yes") { _, _ ->
                clearCurrentConfigRecords()
            }
            .setNegativeButton("No", null)
            .show()
    }

    private fun clearCurrentConfigRecords() {
        val nextcloudConfig = getCurrentNextcloudConfig()
        val backupConfig = getCurrentBackupConfig()

        if (nextcloudConfig == null) {
            Toast.makeText(this, "No current configuration to clear", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            try {
                databaseManager.clearUploadRecordsForConfig(nextcloudConfig, backupConfig)
                Toast.makeText(this@MainActivity, "Current configuration records cleared", Toast.LENGTH_SHORT).show()
                loadDatabaseStats() // Refresh stats after clearing
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Error clearing current config: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadDatabaseStats() {
        lifecycleScope.launch {
            try {
                // Get general database statistics
                val generalStats = databaseManager.getDatabaseStats()

                // Get count for current configuration if available
                val nextcloudConfig = getCurrentNextcloudConfig()
                val backupConfig = getCurrentBackupConfig()

                val currentConfigCount = if (nextcloudConfig != null) {
                    databaseManager.getUploadCountForConfig(nextcloudConfig, backupConfig)
                } else {
                    0
                }

                // Extract upload count from general stats (format: "Configs: X, Backup Configs: Y, Uploads: Z")
                val uploadCount = generalStats.substringAfter("Uploads: ").toIntOrNull() ?: 0

                val statsText = "Upload records: $uploadCount (current config: $currentConfigCount)"

                runOnUiThread {
                    tvDatabaseStats.text = statsText
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvDatabaseStats.text = "Error loading stats: ${e.message}"
                }
            }
        }
    }
}

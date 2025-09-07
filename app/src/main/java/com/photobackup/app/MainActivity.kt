package com.photobackup.app

import android.content.ComponentName
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.photobackup.app.data.PhotoItem
import com.photobackup.app.data.database.DatabaseManager
import com.photobackup.app.databinding.ActivityMainBinding
import com.photobackup.app.service.BackupService
import com.photobackup.app.utils.PhotoScanner
import com.photobackup.app.utils.PreferencesManager
import com.photobackup.app.helpers.PermissionsHelper
import com.photobackup.app.helpers.DirectoryPickerHelper
import com.photobackup.app.helpers.BackupServiceManager
import com.photobackup.app.helpers.UIController
import com.photobackup.app.helpers.ConfigManager
import com.photobackup.app.helpers.PhotoScannerManager
import com.photobackup.app.helpers.DatabaseStatsManager
import com.photobackup.app.helpers.KeyboardManager
import kotlinx.coroutines.launch
import kotlin.toString

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var photoScanner: PhotoScanner
    private lateinit var preferencesManager: PreferencesManager
    private lateinit var databaseManager: DatabaseManager

    // New containers and bottom nav
    private lateinit var homeScrollView: ScrollView
    private lateinit var configScrollView: ScrollView
    private lateinit var helpContainer: View
    private lateinit var bottomNavigation: BottomNavigationView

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
    private lateinit var tvBackupStats: TextView
    private lateinit var tvDatabaseStats: TextView

    // Custom directory picker elements
    private lateinit var btnAddCustomDirectory: Button
    private lateinit var llCustomDirectories: LinearLayout
    private lateinit var tvCustomDirectoryHint: TextView
    private val customDirectories = mutableSetOf<String>()

    // Summary panel views
    private lateinit var tvSummaryServer: TextView
    private lateinit var tvSummaryTargetDir: TextView
    private lateinit var tvSummaryDirs: TextView
    private lateinit var tvSummaryOptions: TextView
    private lateinit var tvSummaryUnbacked: TextView

    private var backupService: BackupService? = null
    private var isBound = false

    private var scannedPhotos: List<PhotoItem> = emptyList()

    private val serviceConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            backupServiceManager.onServiceConnected(service)
            observeBackupProgress()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            backupServiceManager.onServiceDisconnected()
        }
    }

    // Helper components
    private lateinit var permissionsHelper: PermissionsHelper
    private lateinit var directoryPickerHelper: DirectoryPickerHelper
    private lateinit var backupServiceManager: BackupServiceManager
    private lateinit var uiController: UIController
    private lateinit var configManager: ConfigManager
    private lateinit var photoScannerManager: PhotoScannerManager
    private lateinit var databaseStatsManager: DatabaseStatsManager
    private lateinit var keyboardManager: KeyboardManager

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        permissionsHelper.handlePermissionsResult(permissions)
    }

    private val directoryPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            directoryPickerHelper.handleSelectedDirectory(uri)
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
        setupBottomNavigation()

        // Instantiate helpers
        permissionsHelper = PermissionsHelper(this, requestPermissionsLauncher) { loadPhotos() }
        directoryPickerHelper = DirectoryPickerHelper(this) { dirPath ->
            customDirectories.add(dirPath)
            updateCustomDirectoriesUI()
            photoScannerManager.scanPhotos(configManager.getSelectedDirectories()) { photos ->
                scannedPhotos = photos
                updateConfigSummary()
            }
        }
        backupServiceManager = BackupServiceManager(this, serviceConnection)
        uiController = UIController(
            btnStartBackup, btnStopBackup, layoutBackupControls,
            layoutBackupConfiguration, layoutNextcloudConfiguration
        )
        configManager = ConfigManager(
            etServerUrl, etUsername, etPassword, etTargetDirectory,
            cbOrganizeByDate, cbPreserveSourceStructure,
            cbDcimCamera, cbPictures, cbDownloads, cbScreenshots,
            customDirectories, preferencesManager
        )
        photoScannerManager = PhotoScannerManager(
            this, photoScanner, tvPhotoCount, lifecycleScope
        )
        databaseStatsManager = DatabaseStatsManager(
            tvDatabaseStats, databaseManager, lifecycleScope
        )
        // Use configScrollView for keyboard handling on Config tab
        keyboardManager = KeyboardManager(configScrollView) { isVisible, keyboardHeight ->
            onKeyboardVisibilityChanged(isVisible, keyboardHeight)
        }

        keyboardManager.setupKeyboardListener()
        backupServiceManager.bindService()
        loadSavedConfig()
        testNextcloudConnection()
        permissionsHelper.checkAndRequestPermissions()
        databaseStatsManager.loadDatabaseStats(configManager.getCurrentNextcloudConfig(), configManager.getCurrentBackupConfig())
        updateConfigSummary()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
    }

    private fun initializeViews() {
        // Containers and bottom nav
        homeScrollView = findViewById(R.id.homeScrollView)
        configScrollView = findViewById(R.id.configScrollView)
        helpContainer = findViewById(R.id.helpContainer)
        bottomNavigation = findViewById(R.id.bottomNavigation)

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
        tvBackupStats = findViewById(R.id.tvBackupStats)
        tvDatabaseStats = findViewById(R.id.tvDatabaseStats)

        // Custom directory picker views
        btnAddCustomDirectory = findViewById(R.id.btnAddCustomDirectory)
        llCustomDirectories = findViewById(R.id.llCustomDirectories)
        tvCustomDirectoryHint = findViewById(R.id.tvCustomDirectoryHint)

        // Summary panel views
        tvSummaryServer = findViewById(R.id.tvSummaryServer)
        tvSummaryTargetDir = findViewById(R.id.tvSummaryTargetDir)
        tvSummaryDirs = findViewById(R.id.tvSummaryDirs)
        tvSummaryOptions = findViewById(R.id.tvSummaryOptions)
        tvSummaryUnbacked = findViewById(R.id.tvSummaryUnbacked)
    }

    private fun setupBottomNavigation() {
        bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    showHome()
                    true
                }
                R.id.nav_config -> {
                    showConfig()
                    true
                }
                R.id.nav_help -> {
                    showHelp()
                    true
                }
                else -> false
            }
        }
        // Default to Home
        bottomNavigation.selectedItemId = R.id.nav_home
    }

    private fun showHome() {
        homeScrollView.visibility = View.VISIBLE
        configScrollView.visibility = View.GONE
        helpContainer.visibility = View.GONE
    }

    private fun showConfig() {
        homeScrollView.visibility = View.GONE
        configScrollView.visibility = View.VISIBLE
        helpContainer.visibility = View.GONE
    }

    private fun showHelp() {
        homeScrollView.visibility = View.GONE
        configScrollView.visibility = View.GONE
        helpContainer.visibility = View.VISIBLE
    }

    private fun setupUI() {
        // Show single button initially
        btnStartBackup.visibility = View.VISIBLE
        layoutBackupControls.visibility = View.GONE

        // Configuration saving
        btnSaveConfig.setOnClickListener {
            saveConfiguration()
            updateConfigSummary()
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
            loadDatabaseStats()
            updateConfigSummary()
        }
        cbPictures.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats()
            updateConfigSummary()
        }
        cbDownloads.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats()
            updateConfigSummary()
        }
        cbScreenshots.setOnCheckedChangeListener { _, _ ->
            updateSelectedDirectories()
            loadDatabaseStats()
            updateConfigSummary()
        }

        // Mutual exclusivity between organize by date and preserve source structure
        cbOrganizeByDate.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                cbPreserveSourceStructure.isChecked = false
            }
            loadDatabaseStats()
            updateConfigSummary()
        }

        cbPreserveSourceStructure.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                cbOrganizeByDate.isChecked = false
            }
            loadDatabaseStats()
            updateConfigSummary()
        }

        // Custom directory picker
        btnAddCustomDirectory.setOnClickListener {
            openDirectoryPicker()
        }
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

        // Restore custom directories
        val customDirs = backupConfig.sourceDirectories.filter {
            !listOf("/DCIM/Camera", "/Pictures", "/Download", "/Screenshots").contains(it)
        }
        customDirectories.clear()
        customDirectories.addAll(customDirs)
        updateCustomDirectoriesUI()
    }

    private fun updateSelectedDirectories() {
        loadPhotos() // Always reload photos when directory selection changes
    }

    private fun testNextcloudConnection() {
        val config = configManager.getCurrentNextcloudConfig()
        if (config == null || config.serverUrl.isNullOrBlank()) {
            tvConnectionStatus.text = getString(R.string.connection_error, "Server URL required")
            tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
            btnTestConnection.isEnabled = true
            updateConfigSummary()
            return
        }

        btnTestConnection.isEnabled = false
        tvConnectionStatus.text = getString(R.string.testing_connection)

        lifecycleScope.launch {
            try {
                val client = com.photobackup.app.network.NextcloudClient(config, this@MainActivity)
                val success = client.testConnection()

                tvConnectionStatus.text = if (success) {
                    tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_green_dark))
                    getString(R.string.connection_successful)
                } else {
                    tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
                    getString(R.string.connection_failed)
                }
                updateConfigSummary()
            } catch (e: Exception) {
                tvConnectionStatus.text = getString(R.string.connection_error, e.message)
                tvConnectionStatus.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
                updateConfigSummary()
            } finally {
                btnTestConnection.isEnabled = true
            }
        }
    }

    private fun saveConfiguration() {
        configManager.saveConfiguration()
        Toast.makeText(this, getString(R.string.config_saved), Toast.LENGTH_SHORT).show()
    }

    private fun loadPhotos() {
        val selectedDirs = configManager.getSelectedDirectories()
        photoScannerManager.scanPhotos(selectedDirs) { photos ->
            scannedPhotos = photos
            updateConfigSummary()
            // UI update is handled by PhotoScannerManager, but you can add extra logic here if needed
        }
    }

    private fun startBackup() {
        val nextcloudConfig = configManager.getCurrentNextcloudConfig()
        val backupConfig = configManager.getCurrentBackupConfig()
        backupServiceManager.startBackup(
            nextcloudConfig,
            backupConfig,
            scannedPhotos,
            onStarted = {
                btnStartBackup.visibility = View.GONE
                layoutBackupControls.visibility = View.VISIBLE
                layoutBackupConfiguration.visibility = View.GONE
                layoutNextcloudConfiguration.visibility = View.GONE
                tvBackupProgress.text = getString(R.string.backup_started) // Immediate feedback
                Toast.makeText(this, getString(R.string.backup_started), Toast.LENGTH_SHORT).show()
                // Ensure Home tab is visible during backup
                bottomNavigation.selectedItemId = R.id.nav_home
            },
            onError = { errorMsg ->
                Toast.makeText(this, errorMsg, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun stopBackup() {
        backupServiceManager.stopBackup {
            btnStartBackup.visibility = View.VISIBLE
            layoutBackupControls.visibility = View.GONE
            layoutBackupConfiguration.visibility = View.VISIBLE
            layoutNextcloudConfiguration.visibility = View.VISIBLE
            tvBackupProgress.text = getString(R.string.backup_stopped)
            tvBackupStats.visibility = View.GONE
            progressBarBackup.progress = 0
            updateConfigSummary()
        }
    }

    private fun observeBackupProgress() {
        lifecycleScope.launch {
            backupServiceManager.backupService?.backupProgress?.collect { progress ->
                runOnUiThread {
                    if (progress.total > 0) {
                        val percentage = (progress.processed * 100) / progress.total
                        progressBarBackup.progress = percentage
                        tvBackupProgress.text = getString(R.string.backup_progress, progress.currentFile)
                        tvBackupStats.text = getString(R.string.backup_progress_stats,
                            progress.processed,
                            progress.total,
                            progress.uploaded,
                            progress.skipped,
                            progress.failed)
                        tvBackupStats.visibility = View.VISIBLE
                    }

                    if (progress.isComplete) {
                        // When backup completes - show configuration panels and hide controls
                        btnStartBackup.visibility = View.VISIBLE
                        layoutBackupControls.visibility = View.GONE
                        layoutBackupConfiguration.visibility = View.VISIBLE
                        layoutNextcloudConfiguration.visibility = View.VISIBLE
                        tvBackupProgress.text = getString(R.string.backup_completed)
                        tvBackupStats.text = getString(R.string.backup_stats, progress.uploaded, progress.skipped, progress.failed)
                        tvBackupStats.visibility = View.VISIBLE

                        // Refresh database stats after backup completion
                        loadDatabaseStats()
                        updateConfigSummary()
                    }

                    if (progress.error != null) {
                        // When backup stops due to error - show configuration panels and hide controls
                        btnStartBackup.visibility = View.VISIBLE
                        layoutBackupControls.visibility = View.GONE
                        layoutBackupConfiguration.visibility = View.VISIBLE
                        layoutNextcloudConfiguration.visibility = View.VISIBLE
                        tvBackupProgress.text = getString(R.string.backup_error, progress.error)
                        tvBackupStats.visibility = View.GONE

                        // Refresh database stats even after error (in case some files were uploaded)
                        loadDatabaseStats()
                        updateConfigSummary()
                    }
                }
            }
        }
    }


    private fun openDirectoryPicker() {
        // Launch the system directory picker
        directoryPickerLauncher.launch(null)
    }

    private fun updateCustomDirectoriesUI() {
        // Clear existing views
        llCustomDirectories.removeAllViews()

        if (customDirectories.isEmpty()) {
            tvCustomDirectoryHint.visibility = View.VISIBLE
        } else {
            tvCustomDirectoryHint.visibility = View.GONE

            // Add each custom directory as a removable item
            for (dir in customDirectories) {
                val itemView = LayoutInflater.from(this).inflate(R.layout.custom_directory_item, llCustomDirectories, false)

                val checkbox = itemView.findViewById<CheckBox>(R.id.cbCustomDirectory)
                val removeButton = itemView.findViewById<ImageButton>(R.id.btnRemoveCustomDirectory)

                // Set directory name and check it by default
                checkbox.text = dir
                checkbox.isChecked = true

                // Handle remove button click
                removeButton.setOnClickListener {
                    customDirectories.remove(dir)
                    updateCustomDirectoriesUI()
                    updateSelectedDirectories() // Reload photos without this directory
                    Toast.makeText(this, getString(R.string.directory_removed, dir), Toast.LENGTH_SHORT).show()
                }

                // Handle checkbox changes (for future use if we want individual directory control)
                checkbox.setOnCheckedChangeListener { _, _ ->
                    updateSelectedDirectories()
                }

                llCustomDirectories.addView(itemView)
            }
        }
    }

    private fun showClearDatabaseConfirmation() {
        AlertDialog.Builder(this)
            .setTitle("Clear Database")
            .setMessage("Are you sure you want to clear the database? This action cannot be undone.")
            .setPositiveButton("Yes") { _, _ ->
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
                loadDatabaseStats()
                updateConfigSummary()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Error clearing database: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showClearCurrentConfigConfirmation() {
        val nextcloudConfig = configManager.getCurrentNextcloudConfig()
        if (nextcloudConfig == null) {
            Toast.makeText(this, getString(R.string.no_current_config_to_clear), Toast.LENGTH_SHORT).show()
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
        val nextcloudConfig = configManager.getCurrentNextcloudConfig()
        val backupConfig = configManager.getCurrentBackupConfig()

        if (nextcloudConfig == null) {
            Toast.makeText(this, getString(R.string.no_current_config_to_clear), Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            try {
                databaseManager.clearUploadRecordsForConfig(nextcloudConfig, backupConfig)
                Toast.makeText(this@MainActivity, "Current configuration records cleared", Toast.LENGTH_SHORT).show()
                loadDatabaseStats()
                updateConfigSummary()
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
                val nextcloudConfig = configManager.getCurrentNextcloudConfig()
                val backupConfig = configManager.getCurrentBackupConfig()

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
                    updateConfigSummary()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvDatabaseStats.text = getString(R.string.error_loading_stats, e.message)
                }
            }
        }
    }

    private fun updateConfigSummary() {
        val nextcloudConfig = configManager.getCurrentNextcloudConfig()
        val backupConfig = configManager.getCurrentBackupConfig()

        // Server summary with connection status
        val status = tvConnectionStatus.text?.toString()?.ifBlank { "Not tested" } ?: "Not tested"
        val isSuccess = status == getString(R.string.connection_successful)
        val serverText = if (nextcloudConfig != null) {
            "Server: ${nextcloudConfig.serverUrl}"
        } else {
            "Server: Not configured"
        }
        tvSummaryServer.text = serverText

        // Set green checkmark if connection is successful, else remove drawable
        val checkDrawable = if (isSuccess) {
            ContextCompat.getDrawable(this, R.drawable.ic_check_green_24)
        } else {
            null
        }
        tvSummaryServer.setCompoundDrawablesWithIntrinsicBounds(null, null, checkDrawable, null)


        // Target directory summary
        val targetDir = backupConfig.targetDirectory.ifBlank { "/Photos/Backup" }
        tvSummaryTargetDir.text = getString(R.string.summary_target_dir, targetDir)

        // Selected directories
        val selectedDirs = backupConfig.sourceDirectories
        tvSummaryDirs.text = if (selectedDirs.isNotEmpty()) {
            "Selected directories: ${selectedDirs.joinToString(", ")}"
        } else {
            "Selected directories: none"
        }

        // Options summary
        val options = mutableListOf<String>()
        if (backupConfig.organizeByDate) options.add("Organize by date")
        if (backupConfig.preserveSourceStructure) options.add("Preserve structure")
        tvSummaryOptions.text = if (options.isNotEmpty()) {
            "Options: ${options.joinToString(", ")}"
        } else {
            "Options: default"
        }

        // Unbacked photos count (async)
        updateUnbackedCount()
    }

    private fun updateUnbackedCount() {
        val photos = if (scannedPhotos.isNotEmpty()) scannedPhotos else photoScannerManager.scannedPhotos
        if (photos.isEmpty()) {
            tvSummaryUnbacked.text = getString(R.string.summary_unbacked_zero)
            return
        }
        val nextcloudConfig = configManager.getCurrentNextcloudConfig()
        val backupConfig = configManager.getCurrentBackupConfig()
        lifecycleScope.launch {
            try {
                val count = if (nextcloudConfig != null) {
                    val paths = photos.map { it.absolutePath }
                    val notUploaded = databaseManager.filterAlreadyUploadedFiles(paths, nextcloudConfig, backupConfig)
                    notUploaded.size
                } else {
                    photos.size
                }
                runOnUiThread {
                    tvSummaryUnbacked.text = getString(R.string.summary_unbacked_count, count)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    tvSummaryUnbacked.text = getString(R.string.summary_unbacked_error)
                }
            }
        }
    }

    private fun onKeyboardVisibilityChanged(isVisible: Boolean, keyboardHeight: Int) {
        val scrollView = configScrollView

        if (isVisible) {
            // Keyboard is shown - add bottom padding to ScrollView
            scrollView.setPadding(
                scrollView.paddingLeft,
                scrollView.paddingTop,
                scrollView.paddingRight,
                keyboardHeight
            )

            // Delay scrolling to allow layout changes to take effect
            scrollView.postDelayed({
                currentFocus?.let { focusedView ->
                    if (focusedView is EditText) {
                        scrollToView(focusedView)
                    }
                }
            }, 100)
        } else {
            // Keyboard is hidden - restore original padding
            scrollView.setPadding(
                scrollView.paddingLeft,
                scrollView.paddingTop,
                scrollView.paddingRight,
                16 // Restore original 16dp padding from layout
            )
        }
    }

    private fun scrollToView(view: View) {
        val scrollView = configScrollView

        scrollView.post {
            // Get the view's location in the ScrollView's coordinate system
            val location = IntArray(2)
            view.getLocationInWindow(location)
            val viewY = location[1]

            val scrollLocation = IntArray(2)
            scrollView.getLocationInWindow(scrollLocation)
            val scrollViewY = scrollLocation[1]

            // Calculate the view's position relative to the ScrollView
            val relativeViewTop = viewY - scrollViewY + scrollView.scrollY
            val relativeViewBottom = relativeViewTop + view.height

            // Account for the keyboard padding
            val availableHeight = scrollView.height - scrollView.paddingBottom
            val extraPadding = 50 // Extra space above the input

            // Calculate target scroll position to show the view comfortably above the keyboard
            val targetScrollY = relativeViewTop - extraPadding

            // Ensure we don't scroll past the content bounds
            val contentHeight = scrollView.getChildAt(0).height
            val maxScrollY = contentHeight - availableHeight
            val finalScrollY = targetScrollY.coerceIn(0, maxOf(0, maxScrollY))

            // Only scroll if necessary
            val currentScrollY = scrollView.scrollY
            val isViewVisible = relativeViewTop >= currentScrollY + extraPadding &&
                               relativeViewBottom <= currentScrollY + availableHeight - extraPadding

            if (!isViewVisible) {
                scrollView.smoothScrollTo(0, finalScrollY)
            }
        }
    }
}

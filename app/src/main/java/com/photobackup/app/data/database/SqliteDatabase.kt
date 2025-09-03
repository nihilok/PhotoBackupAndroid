package com.photobackup.app.data.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.photobackup.app.data.BackupConfig
import com.photobackup.app.data.NextcloudConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import java.security.MessageDigest

class SqliteDatabase private constructor(context: Context) {
    private val dbHelper = DatabaseHelper(context)
    private val json = Json { 
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    companion object {
        @Volatile
        private var INSTANCE: SqliteDatabase? = null
        private const val DATABASE_NAME = "photo_backup.db"
        private const val DATABASE_VERSION = 1
        
        // Table and column names
        private const val TABLE_UPLOADS = "uploads"
        private const val COLUMN_ID = "id"
        private const val COLUMN_HASH = "hash"
        private const val COLUMN_NEXTCLOUD_CONFIG_HASH = "nextcloud_config_hash"
        private const val COLUMN_BACKUP_CONFIG_HASH = "backup_config_hash"
        private const val COLUMN_SOURCE_FILE = "source_file"
        private const val COLUMN_UPLOAD_TIMESTAMP = "upload_timestamp"

        fun getInstance(context: Context): SqliteDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = SqliteDatabase(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    private class DatabaseHelper(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            val createTableQuery = """
                CREATE TABLE $TABLE_UPLOADS (
                    $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                    $COLUMN_HASH TEXT UNIQUE NOT NULL,
                    $COLUMN_NEXTCLOUD_CONFIG_HASH TEXT NOT NULL,
                    $COLUMN_BACKUP_CONFIG_HASH TEXT NOT NULL,
                    $COLUMN_SOURCE_FILE TEXT NOT NULL,
                    $COLUMN_UPLOAD_TIMESTAMP INTEGER NOT NULL
                )
            """.trimIndent()
            
            db.execSQL(createTableQuery)
            
            // Create index for faster lookups
            db.execSQL("CREATE INDEX idx_hash ON $TABLE_UPLOADS($COLUMN_HASH)")
            db.execSQL("CREATE INDEX idx_config_hashes ON $TABLE_UPLOADS($COLUMN_NEXTCLOUD_CONFIG_HASH, $COLUMN_BACKUP_CONFIG_HASH)")
            db.execSQL("CREATE INDEX idx_source_file ON $TABLE_UPLOADS($COLUMN_SOURCE_FILE)")
            
            android.util.Log.d("SqliteDatabase", "Database created with table $TABLE_UPLOADS")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // For now, just recreate the table
            db.execSQL("DROP TABLE IF EXISTS $TABLE_UPLOADS")
            onCreate(db)
        }
    }

    private fun createNextcloudConfigHash(config: NextcloudConfig): String {
        val hashInput = "${config.username}|${config.serverUrl}"
        val hash = generateHash(hashInput)
        android.util.Log.d("SqliteDatabase", "Nextcloud config hash: '$hashInput' -> '$hash'")
        return hash
    }

    private fun createBackupConfigHash(config: BackupConfig): String {
        val selectedDirsJson = json.encodeToString(config.sourceDirectories)
        val hashInput = "$selectedDirsJson|${config.targetDirectory}|${config.organizeByDate}|${config.preserveSourceStructure}"
        val hash = generateHash(hashInput)
        android.util.Log.d("SqliteDatabase", "Backup config hash: '$hashInput' -> '$hash'")
        return hash
    }

    private fun createUploadHash(nextcloudConfigHash: String, backupConfigHash: String, sourceFile: String): String {
        return generateHash("$nextcloudConfigHash|$backupConfigHash|$sourceFile")
    }

    suspend fun isFileUploaded(
        sourceFile: String,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): Boolean = withContext(Dispatchers.IO) {
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        val uploadHash = createUploadHash(nextcloudConfigHash, backupConfigHash, sourceFile)
        
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            TABLE_UPLOADS,
            arrayOf(COLUMN_ID),
            "$COLUMN_HASH = ?",
            arrayOf(uploadHash),
            null, null, null, "1"
        )
        
        val exists = cursor.count > 0
        cursor.close()
        
        return@withContext exists
    }

    suspend fun markFileAsUploaded(
        sourceFile: String,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) = withContext(Dispatchers.IO) {
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        val uploadHash = createUploadHash(nextcloudConfigHash, backupConfigHash, sourceFile)
        
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_HASH, uploadHash)
            put(COLUMN_NEXTCLOUD_CONFIG_HASH, nextcloudConfigHash)
            put(COLUMN_BACKUP_CONFIG_HASH, backupConfigHash)
            put(COLUMN_SOURCE_FILE, sourceFile)
            put(COLUMN_UPLOAD_TIMESTAMP, System.currentTimeMillis())
        }
        
        try {
            val result = db.insertWithOnConflict(TABLE_UPLOADS, null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (result != -1L) {
                android.util.Log.d("SqliteDatabase", "Marked file as uploaded: ${sourceFile.substringAfterLast("/")}")
            }
        } catch (e: Exception) {
            android.util.Log.e("SqliteDatabase", "Error marking file as uploaded: ${e.message}", e)
        }
    }

    suspend fun markFilesAsUploaded(
        sourceFiles: List<String>,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) = withContext(Dispatchers.IO) {
        if (sourceFiles.isEmpty()) return@withContext
        
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            var insertedCount = 0
            sourceFiles.forEach { sourceFile ->
                val uploadHash = createUploadHash(nextcloudConfigHash, backupConfigHash, sourceFile)
                val values = ContentValues().apply {
                    put(COLUMN_HASH, uploadHash)
                    put(COLUMN_NEXTCLOUD_CONFIG_HASH, nextcloudConfigHash)
                    put(COLUMN_BACKUP_CONFIG_HASH, backupConfigHash)
                    put(COLUMN_SOURCE_FILE, sourceFile)
                    put(COLUMN_UPLOAD_TIMESTAMP, System.currentTimeMillis())
                }
                
                val result = db.insertWithOnConflict(TABLE_UPLOADS, null, values, SQLiteDatabase.CONFLICT_IGNORE)
                if (result != -1L) {
                    insertedCount++
                }
            }
            db.setTransactionSuccessful()
            android.util.Log.d("SqliteDatabase", "Batch marked $insertedCount new files as uploaded out of ${sourceFiles.size}")
        } catch (e: Exception) {
            android.util.Log.e("SqliteDatabase", "Error in batch marking files: ${e.message}", e)
        } finally {
            db.endTransaction()
        }
    }

    suspend fun filterAlreadyUploadedFiles(
        files: List<String>,
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): List<String> = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext emptyList()
        
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        
        // Create a batch query to check all files at once
        val uploadHashes = files.map { sourceFile ->
            sourceFile to createUploadHash(nextcloudConfigHash, backupConfigHash, sourceFile)
        }.toMap()
        
        val db = dbHelper.readableDatabase
        val placeholders = uploadHashes.values.joinToString(",") { "?" }
        val cursor = db.query(
            TABLE_UPLOADS,
            arrayOf(COLUMN_HASH),
            "$COLUMN_HASH IN ($placeholders)",
            uploadHashes.values.toTypedArray(),
            null, null, null
        )
        
        val existingHashes = mutableSetOf<String>()
        while (cursor.moveToNext()) {
            existingHashes.add(cursor.getString(0))
        }
        cursor.close()
        
        // Return files that are NOT already uploaded
        return@withContext files.filter { file ->
            val hash = uploadHashes[file]
            hash !in existingHashes
        }
    }

    suspend fun getUploadedFilesForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): List<String> = withContext(Dispatchers.IO) {
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            TABLE_UPLOADS,
            arrayOf(COLUMN_SOURCE_FILE),
            "$COLUMN_NEXTCLOUD_CONFIG_HASH = ? AND $COLUMN_BACKUP_CONFIG_HASH = ?",
            arrayOf(nextcloudConfigHash, backupConfigHash),
            null, null, COLUMN_UPLOAD_TIMESTAMP
        )
        
        val files = mutableListOf<String>()
        while (cursor.moveToNext()) {
            files.add(cursor.getString(0))
        }
        cursor.close()
        
        return@withContext files
    }

    suspend fun getUploadCountForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ): Int = withContext(Dispatchers.IO) {
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)
        
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            TABLE_UPLOADS,
            arrayOf("COUNT(*)"),
            "$COLUMN_NEXTCLOUD_CONFIG_HASH = ? AND $COLUMN_BACKUP_CONFIG_HASH = ?",
            arrayOf(nextcloudConfigHash, backupConfigHash),
            null, null, null
        )
        
        val count = if (cursor.moveToFirst()) cursor.getInt(0) else 0
        cursor.close()
        
        return@withContext count
    }

    suspend fun removeUploadRecord(sourceFile: String) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val deletedRows = db.delete(
            TABLE_UPLOADS,
            "$COLUMN_SOURCE_FILE = ?",
            arrayOf(sourceFile)
        )
        
        if (deletedRows > 0) {
            android.util.Log.d("SqliteDatabase", "Removed $deletedRows upload records for file: ${sourceFile.substringAfterLast("/")}")
        }
    }

    suspend fun clearAllUploadRecords() = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val deletedRows = db.delete(TABLE_UPLOADS, null, null)
        android.util.Log.d("SqliteDatabase", "Cleared all upload records: $deletedRows rows deleted")
    }

    suspend fun clearUploadRecordsForConfig(
        nextcloudConfig: NextcloudConfig,
        backupConfig: BackupConfig
    ) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val nextcloudConfigHash = createNextcloudConfigHash(nextcloudConfig)
        val backupConfigHash = createBackupConfigHash(backupConfig)

        val whereClause = "$COLUMN_NEXTCLOUD_CONFIG_HASH = ? AND $COLUMN_BACKUP_CONFIG_HASH = ?"
        val whereArgs = arrayOf(nextcloudConfigHash, backupConfigHash)

        val deletedRows = db.delete(TABLE_UPLOADS, whereClause, whereArgs)
        android.util.Log.d("SqliteDatabase", "Cleared upload records for current config: $deletedRows rows deleted")
    }

    suspend fun cleanupDeletedFiles(existingFiles: Set<String>) = withContext(Dispatchers.IO) {
        if (existingFiles.isEmpty()) {
            // If no files exist, clear everything
            clearAllUploadRecords()
            return@withContext
        }
        
        val db = dbHelper.writableDatabase
        val placeholders = existingFiles.joinToString(",") { "?" }
        val deletedRows = db.delete(
            TABLE_UPLOADS,
            "$COLUMN_SOURCE_FILE NOT IN ($placeholders)",
            existingFiles.toTypedArray()
        )
        
        if (deletedRows > 0) {
            android.util.Log.d("SqliteDatabase", "Cleaned up $deletedRows deleted file records")
        }
    }

    // Debug methods
    suspend fun getDatabaseStats(): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(TABLE_UPLOADS, arrayOf("COUNT(*)"), null, null, null, null, null)
        val uploadCount = if (cursor.moveToFirst()) cursor.getInt(0) else 0
        cursor.close()
        
        return@withContext Triple(0, 0, uploadCount) // Keep same format as old interface
    }

    fun testSharedPreferences(): String {
        // For SQLite, we'll test database connectivity instead
        return try {
            val db = dbHelper.readableDatabase
            val cursor = db.query(TABLE_UPLOADS, arrayOf("COUNT(*)"), null, null, null, null, null)
            val count = if (cursor.moveToFirst()) cursor.getInt(0) else 0
            cursor.close()
            "SQLite test: database accessible=true, record count=$count"
        } catch (e: Exception) {
            "SQLite test: database accessible=false, error=${e.message}"
        }
    }

    suspend fun debugDumpDatabase(): String = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.query(
            TABLE_UPLOADS, 
            arrayOf(COLUMN_SOURCE_FILE, COLUMN_NEXTCLOUD_CONFIG_HASH, COLUMN_BACKUP_CONFIG_HASH, COLUMN_UPLOAD_TIMESTAMP),
            null, null, null, null, 
            "$COLUMN_UPLOAD_TIMESTAMP DESC", 
            "10" // Limit to 10 most recent
        )
        
        val sb = StringBuilder()
        sb.append("=== SQLITE DATABASE DUMP ===\n")
        
        // Get actual total count
        val totalCursor = db.query(TABLE_UPLOADS, arrayOf("COUNT(*)"), null, null, null, null, null)
        val actualTotal = if (totalCursor.moveToFirst()) totalCursor.getInt(0) else 0
        totalCursor.close()
        
        sb.append("Total uploads: $actualTotal\n")
        
        if (actualTotal == 0) {
            sb.append("Database is empty\n")
        } else {
            var count = 0
            while (cursor.moveToNext() && count < 5) {
                val sourceFile = cursor.getString(0)
                val nextcloudHash = cursor.getString(1)
                val backupHash = cursor.getString(2)
                val timestamp = cursor.getLong(3)
                
                sb.append("Upload: ${sourceFile.substringAfterLast("/")}\n")
                sb.append("  NextcloudHash: $nextcloudHash\n")
                sb.append("  BackupHash: $backupHash\n")
                sb.append("  Timestamp: $timestamp\n")
                count++
            }
            if (actualTotal > 5) {
                sb.append("... and ${actualTotal - 5} more\n")
            }
        }
        cursor.close()
        
        sb.append("=========================\n")
        return@withContext sb.toString()
    }

    private fun generateHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(input.toByteArray())
        return hashBytes.joinToString("") { "%02x".format(it) }.take(16)
    }
}
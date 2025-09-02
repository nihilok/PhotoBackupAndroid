package com.photobackup.app.data

data class NextcloudConfig(
    val serverUrl: String,
    val username: String,
    val password: String
)

data class BackupConfig(
    val sourceDirectories: List<String>,
    val targetDirectory: String,
    val organizeByDate: Boolean = false,
    val preserveSourceStructure: Boolean = false
)

data class PhotoItem(
    val id: Long,
    val displayName: String,
    val relativePath: String,
    val absolutePath: String,
    val dateAdded: Long,
    val dateTaken: Long,
    val size: Long,
    val mimeType: String
)

data class BackupProgress(
    val currentFile: String = "",
    val processed: Int = 0,
    val total: Int = 0,
    val uploaded: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val isComplete: Boolean = false,
    val error: String? = null
)

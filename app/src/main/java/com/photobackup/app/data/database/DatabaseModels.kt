package com.photobackup.app.data.database

import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.Serializable
import java.security.MessageDigest

@InternalSerializationApi @Serializable
data class UploadRecord(
    val nextcloudConfigHash: String,
    val backupConfigHash: String,
    val sourceFile: String,
    val uploadTimestamp: Long = System.currentTimeMillis()
) {
    val hash: String get() = generateHash("$nextcloudConfigHash|$backupConfigHash|$sourceFile")
}

@InternalSerializationApi @Serializable
data class DatabaseStorage(
    val uploads: Map<String, UploadRecord> = emptyMap()
)

private fun generateHash(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val hashBytes = digest.digest(input.toByteArray())
    return hashBytes.joinToString("") { "%02x".format(it) }.take(16) // Use first 16 chars for readability
}
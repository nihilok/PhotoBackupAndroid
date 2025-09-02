package com.photobackup.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.photobackup.app.data.NextcloudConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

class NextcloudClient(private val config: NextcloudConfig, private val context: Context? = null) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val original = chain.request()
            val credentials = Credentials.basic(config.username, config.password)
            val request = original.newBuilder()
                .header("Authorization", credentials)
                .header("User-Agent", "PhotoBackupAndroid/1.0")
                .header("Accept", "*/*")
                .header("Accept-Encoding", "gzip, deflate")
                .header("Connection", "keep-alive")
                .build()
            chain.proceed(request)
        }
        .build()

    private val baseUrl = "${config.serverUrl.trimEnd('/')}/remote.php/dav/files/${config.username}"

    suspend fun testConnection(): Boolean = withContext(Dispatchers.IO) {
        try {
            android.util.Log.d("NextcloudClient", "=== Starting Connection Test ===")
            android.util.Log.d("NextcloudClient", "Server URL: ${config.serverUrl}")
            android.util.Log.d("NextcloudClient", "Username: ${config.username}")
            android.util.Log.d("NextcloudClient", "WebDAV URL: $baseUrl")

            // Check network connectivity first
            if (!checkNetworkConnectivity()) {
                android.util.Log.e("NextcloudClient", "No network connectivity available")
                return@withContext false
            }

            // Test DNS resolution
            val hostname = config.serverUrl.replace("https://", "").replace("http://", "").split("/")[0]
            try {
                val addresses = InetAddress.getAllByName(hostname)
                android.util.Log.d("NextcloudClient", "DNS resolution for $hostname:")
                addresses.forEach { addr ->
                    android.util.Log.d("NextcloudClient", "  -> ${addr.hostAddress}")
                }
            } catch (e: Exception) {
                android.util.Log.e("NextcloudClient", "DNS resolution failed for $hostname: ${e.message}")
                return@withContext false
            }

            // Test basic server connectivity with shorter timeout
            android.util.Log.d("NextcloudClient", "Testing basic server connectivity...")
            val statusUrl = "${config.serverUrl.trimEnd('/')}/status.php"

            val quickClient = client.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()

            val statusRequest = Request.Builder()
                .url(statusUrl)
                .get()
                .build()

            val statusResponse = quickClient.newCall(statusRequest).execute()
            android.util.Log.d("NextcloudClient", "Status check result: ${statusResponse.code}")

            if (!statusResponse.isSuccessful) {
                val errorBody = statusResponse.body?.string() ?: "No response body"
                android.util.Log.e("NextcloudClient", "Status check failed: code=${statusResponse.code}, body=$errorBody")
                statusResponse.close()
                return@withContext false
            }
            statusResponse.close()

            // Test WebDAV with proper headers
            android.util.Log.d("NextcloudClient", "Testing WebDAV connectivity...")
            val propfindBody = """<?xml version="1.0" encoding="utf-8" ?>
                <D:propfind xmlns:D="DAV:">
                    <D:prop>
                        <D:displayname/>
                        <D:resourcetype/>
                    </D:prop>
                </D:propfind>""".trimIndent()

            val request = Request.Builder()
                .url(baseUrl)
                .method("PROPFIND", propfindBody.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "0")
                .header("Content-Type", "application/xml; charset=utf-8")
                .header("User-Agent", "PhotoBackupAndroid/1.0")
                .build()

            val response = quickClient.newCall(request).execute()
            val isSuccess = response.isSuccessful || response.code == 207 // WebDAV Multi-Status

            if (!isSuccess) {
                val errorBody = response.body?.string() ?: "No response body"
                android.util.Log.e("NextcloudClient", "WebDAV test failed: code=${response.code}")
                android.util.Log.e("NextcloudClient", "Response headers: ${response.headers}")
                android.util.Log.e("NextcloudClient", "Error body: $errorBody")
            } else {
                android.util.Log.d("NextcloudClient", "✓ Connection test successful: code=${response.code}")
            }

            response.close()
            return@withContext isSuccess

        } catch (e: Exception) {
            android.util.Log.e("NextcloudClient", "Connection test failed with exception: ${e.message}", e)
            return@withContext false
        }
    }

    private fun checkNetworkConnectivity(): Boolean {
        context?.let { ctx ->
            val connectivityManager = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false

            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

            android.util.Log.d("NextcloudClient", "Network status: hasInternet=$hasInternet, hasValidated=$hasValidated")

            return hasInternet && hasValidated
        }

        // Fallback if context is not available
        android.util.Log.w("NextcloudClient", "No context available for network check")
        return true
    }

    suspend fun createDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanPath = path.ensureStartsWithSlash().removeSuffix("/")

            // First check if the final directory already exists - if so, we're done
            val finalDirUrl = "$baseUrl$cleanPath"
            val checkRequest = Request.Builder()
                .url(finalDirUrl)
                .method("PROPFIND", "".toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .header("User-Agent", "PhotoBackupAndroid/1.0")
                .build()

            val checkResponse = client.newCall(checkRequest).execute()
            val finalDirExists = checkResponse.isSuccessful || checkResponse.code == 207
            checkResponse.close()

            if (finalDirExists) {
                android.util.Log.d("NextcloudClient", "Directory already exists: $cleanPath")
                return@withContext true
            }

            // Directory doesn't exist, so create the hierarchy
            android.util.Log.d("NextcloudClient", "Creating directory hierarchy for: $cleanPath")

            // Split the path into segments and create each parent directory first
            val segments = cleanPath.split("/").filter { it.isNotEmpty() }
            var currentPath = ""

            for (segment in segments) {
                currentPath += "/$segment"

                val url = "$baseUrl$currentPath"
                android.util.Log.d("NextcloudClient", "Creating directory: $url")

                val request = Request.Builder()
                    .url(url)
                    .method("MKCOL", null)
                    .header("User-Agent", "PhotoBackupAndroid/1.0")
                    .build()

                val response = client.newCall(request).execute()
                val isSuccess = response.isSuccessful || response.code == 405 // 405 means directory already exists

                if (!isSuccess && response.code != 405) {
                    val errorBody = response.body?.string() ?: "No response body"
                    android.util.Log.e("NextcloudClient", "createDirectory failed for $currentPath: code=${response.code}, body=$errorBody")
                    response.close()
                    return@withContext false
                }

                response.close()
            }

            true
        } catch (e: Exception) {
            android.util.Log.e("NextcloudClient", "createDirectory exception: ${e.message}", e)
            false
        }
    }

    suspend fun fileExists(path: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = "$baseUrl${path.ensureStartsWithSlash()}"
            val request = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "PhotoBackupAndroid/1.0")
                .build()

            val response = client.newCall(request).execute()
            val exists = response.isSuccessful

            android.util.Log.d("NextcloudClient", "fileExists check for $path: $exists (code: ${response.code})")

            response.close()
            exists
        } catch (e: Exception) {
            android.util.Log.e("NextcloudClient", "fileExists exception for $path: ${e.message}", e)
            false
        }
    }

    suspend fun uploadFile(localFile: File, remotePath: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!localFile.exists()) {
                android.util.Log.e("NextcloudClient", "Local file does not exist: ${localFile.absolutePath}")
                return@withContext false
            }

            val url = "$baseUrl${remotePath.ensureStartsWithSlash()}"
            android.util.Log.d("NextcloudClient", "Uploading file to: $url")

            val mediaType = when {
                remotePath.endsWith(".jpg", true) || remotePath.endsWith(".jpeg", true) -> "image/jpeg"
                remotePath.endsWith(".png", true) -> "image/png"
                remotePath.endsWith(".gif", true) -> "image/gif"
                remotePath.endsWith(".mp4", true) -> "video/mp4"
                remotePath.endsWith(".mov", true) -> "video/quicktime"
                else -> "application/octet-stream"
            }.toMediaType()

            val requestBody = localFile.readBytes().toRequestBody(mediaType)

            val request = Request.Builder()
                .url(url)
                .put(requestBody)
                .header("User-Agent", "PhotoBackupAndroid/1.0")
                .header("Content-Length", localFile.length().toString())
                .build()

            val response = client.newCall(request).execute()
            val isSuccess = response.isSuccessful

            if (!isSuccess) {
                val errorBody = response.body?.string() ?: "No response body"
                android.util.Log.e("NextcloudClient", "uploadFile failed: code=${response.code}, body=$errorBody")
            } else {
                android.util.Log.d("NextcloudClient", "File uploaded successfully: $remotePath")
            }

            response.close()
            isSuccess
        } catch (error: Exception) {
            android.util.Log.e("NextcloudClient", "uploadFile exception for $remotePath: ${error.message}", error)
            false
        }
    }

    fun createTargetPath(
        baseDirectory: String,
        fileName: String,
        organizeByDate: Boolean,
        preserveSourceStructure: Boolean,
        sourceRelativePath: String
    ): String {
        val cleanBaseDir = baseDirectory.removeSuffix("/")

        if (preserveSourceStructure) {
            // Use the source directory structure within the target directory
            val sourceDirPath = sourceRelativePath.substringBeforeLast("/")
            return if (sourceDirPath.isNotEmpty()) {
                "$cleanBaseDir/$sourceDirPath"
            } else {
                cleanBaseDir
            }
        }

        if (organizeByDate) {
            try {
                // Try to extract date from filename (assuming format like IMG_20231225_123456.jpg)
                val datePattern = Regex("""(\d{4})(\d{2})(\d{2})""")
                val match = datePattern.find(fileName)

                if (match != null) {
                    val year = match.groupValues[1]
                    val month = match.groupValues[2]
                    return "$cleanBaseDir/$year/$month"
                }
            } catch (e: Exception) {
                // Fall back to current date if parsing fails
            }

            // Fallback to current date
            val currentDate = SimpleDateFormat("yyyy/MM", Locale.getDefault()).format(Date())
            return "$cleanBaseDir/$currentDate"
        }

        // No organization - just use base directory
        return cleanBaseDir
    }

    // Keep the old method for backward compatibility
    fun createDateBasedPath(baseDirectory: String, fileName: String, organizeByDate: Boolean): String {
        return createTargetPath(baseDirectory, fileName, organizeByDate, false, "")
    }

    private fun String.ensureStartsWithSlash(): String {
        return if (startsWith("/")) this else "/$this"
    }
}

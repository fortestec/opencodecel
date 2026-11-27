package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.example.data.model.DownloadRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DeviceFileSaver {

    suspend fun saveToDownloads(
        context: Context,
        fileName: String,
        remotePath: String,
        bytes: ByteArray
    ): Result<DownloadRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val sanitizedName = fileName.ifBlank { "arquivo_opencode.txt" }
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val mimeType = guessMimeType(sanitizedName)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, sanitizedName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/OpenCode"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }

                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Não foi possível criar arquivo na pasta Downloads.")

                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                } ?: error("Falha ao abrir fluxo de escrita em Downloads.")

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)

                DownloadRecord(
                    fileName = sanitizedName,
                    remotePath = remotePath,
                    savedLocation = "Downloads/OpenCode/$sanitizedName",
                    savedUriString = uri.toString(),
                    bytes = bytes.size.toLong(),
                    timestamp = System.currentTimeMillis()
                )
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                    "OpenCode"
                ).apply { mkdirs() }
                val target = uniqueFile(dir, sanitizedName)
                target.writeBytes(bytes)
                DownloadRecord(
                    fileName = target.name,
                    remotePath = remotePath,
                    savedLocation = target.absolutePath,
                    savedUriString = Uri.fromFile(target).toString(),
                    bytes = bytes.size.toLong(),
                    timestamp = System.currentTimeMillis()
                )
            }
        }
    }

    suspend fun writeToUri(
        context: Context,
        uri: Uri,
        bytes: ByteArray
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
            } ?: error("Não foi possível gravar no local escolhido.")
            Unit
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dotIdx = name.lastIndexOf('.')
        val base = if (dotIdx > 0) name.substring(0, dotIdx) else name
        val ext = if (dotIdx > 0) name.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return "application/octet-stream"
        return when (ext) {
            "kt", "kts", "java", "ts", "tsx", "js", "jsx", "py", "rs", "go",
            "c", "cpp", "h", "hpp", "cs", "rb", "php", "sh", "bash", "zsh",
            "yaml", "yml", "toml", "md", "sql", "env", "gitignore", "dockerfile" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
        }
    }
}

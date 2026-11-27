package com.example.data.remote

import android.util.Base64
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionStatus
import com.example.data.model.MessagePart
import com.example.data.model.OpenCodeSession
import com.example.data.model.PromptMode
import com.example.data.model.RemoteFileContent
import com.example.data.model.RemoteFileNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class OpenCodeApiClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val detectedPrefixByHost = ConcurrentHashMap<String, String>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val original = chain.request()
            val updated = original.newBuilder()
                .header("ngrok-skip-browser-warning", "true")
                .header("User-Agent", "OpenCodeRemoteAndroid/1.0")
                .build()
            chain.proceed(updated)
        }
        .build()

    private val sseClient = client.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun normalizeBaseUrl(rawUrl: String): String {
        val extracted = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
            .find(rawUrl.trim())
            ?.value
            ?: rawUrl.trim()

        val withScheme = if (extracted.startsWith("http://", ignoreCase = true) ||
            extracted.startsWith("https://", ignoreCase = true)
        ) {
            extracted
        } else {
            "https://$extracted"
        }

        val parsed = withScheme.toHttpUrlOrNull() ?: return withScheme.trimEnd('/')
        val cleanPath = parsed.encodedPath
            .trimEnd('/')
            .removeSuffix("/doc")
            .removeSuffix("/app")
            .removeSuffix("/api")
            .trimEnd('/')

        return "${parsed.scheme}://${parsed.host}" +
            (if ((parsed.scheme == "http" && parsed.port != 80) ||
                (parsed.scheme == "https" && parsed.port != 443)
            ) ":${parsed.port}" else "") +
            cleanPath
    }

    suspend fun testConnection(rawUrl: String, directoryOverride: String? = null): ConnectionStatus.Connected =
        withContext(Dispatchers.IO) {
            val baseUrl = normalizeBaseUrl(rawUrl)
            require(baseUrl.toHttpUrlOrNull() != null) {
                "URL do ngrok inválida. Ex: https://meu-pc.ngrok-free.app"
            }

            var version = "OpenCode"
            var healthy = false
            var resolvedPrefix = ""
            var lastFailure: Throwable? = null

            // Probe both OpenCode v1 root routes and v2 /api routes
            val probes = listOf(
                "" to "/global/health",
                "" to "/health",
                "" to "/session",
                "/api" to "/info",
                "/api" to "/health",
                "/api" to "/session",
                "/api" to "/sessions"
            )

            for ((prefix, path) in probes) {
                val res = executeGet(buildUrl(baseUrl, prefix + path, if (path.contains("session")) directoryOverride else null))
                if (res.isSuccess) {
                    val body = res.getOrThrow().trim()
                    // Ignore HTML SPA index shells so we don't false-positive on frontend pages
                    if (body.startsWith("<")) continue

                    val jsonObj = runCatching { JSONObject(body) }.getOrNull()
                    if (jsonObj != null && jsonObj.has("healthy") && !jsonObj.optBoolean("healthy", true)) {
                        continue
                    }
                    version = jsonObj?.optString("version", version)?.ifBlank { version } ?: version
                    resolvedPrefix = prefix
                    healthy = true
                    break
                } else {
                    val err = res.exceptionOrNull()
                    // If ngrok explicitly told us the tunnel is offline or refused, fail fast with clear diagnosis
                    if (err is NgrokTunnelException) {
                        throw err
                    }
                    lastFailure = err
                }
            }

            if (!healthy) {
                // Check root "/" once to surface ngrok error headers/messages clearly
                val rootCheck = executeGet(buildUrl(baseUrl, "/"))
                val rootErr = rootCheck.exceptionOrNull()
                if (rootErr is NgrokTunnelException) {
                    throw rootErr
                }
                if (lastFailure?.message?.contains("404") == true) {
                    throw IllegalStateException(
                        "Túnel acessível, mas o OpenCode não respondeu nessa porta (HTTP 404). " +
                            "Verifique se 'opencode serve --port 4096' está rodando no PC na mesma porta do ngrok."
                    )
                }
                throw lastFailure
                    ?: IllegalStateException("Não foi possível conectar ao servidor OpenCode.")
            }

            detectedPrefixByHost[baseUrl] = resolvedPrefix

            // Inspect PC directories via /path
            var worktree = ""
            var directory = directoryOverride.orEmpty()
            var home = ""
            val pathRes = executeGet(buildUrl(baseUrl, "$resolvedPrefix/path", directoryOverride))
            if (pathRes.isSuccess) {
                runCatching {
                    val obj = JSONObject(pathRes.getOrThrow())
                    worktree = obj.optString("worktree", "")
                    if (directory.isBlank()) {
                        directory = obj.optString("directory", worktree)
                    }
                    home = obj.optString("home", obj.optString("homeDir", ""))
                }
            }

            ConnectionStatus.Connected(
                baseUrl = baseUrl,
                version = version,
                worktree = worktree.ifBlank { directory },
                directory = directory.ifBlank { worktree },
                home = home
            )
        }

    private fun prefixFor(baseUrl: String): String =
        detectedPrefixByHost[normalizeBaseUrl(baseUrl)].orEmpty()

    suspend fun listSessions(baseUrl: String, directory: String? = null): List<OpenCodeSession> =
        withContext(Dispatchers.IO) {
            val prefix = prefixFor(baseUrl)
            val url = buildUrl(baseUrl, "$prefix/session", directory)
            val res = executeGet(url)
            if (res.isSuccess) return@withContext parseSessions(res.getOrThrow())
            val altUrl = buildUrl(baseUrl, "$prefix/sessions", directory)
            val altBody = executeGet(altUrl).getOrElse { throw res.exceptionOrNull() ?: it }
            parseSessions(altBody)
        }

    suspend fun createSession(
        baseUrl: String,
        title: String? = null,
        directory: String? = null
    ): OpenCodeSession = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(baseUrl, "$prefix/session", directory)
        val payload = JSONObject().apply {
            if (!title.isNullOrBlank()) put("title", title.trim())
        }
        val body = executePostJson(url, payload.toString()).getOrThrow()
        parseSingleSession(JSONObject(body))
    }

    suspend fun deleteSession(baseUrl: String, sessionId: String, directory: String? = null) =
        withContext(Dispatchers.IO) {
            val prefix = prefixFor(baseUrl)
            val url = buildUrl(baseUrl, "$prefix/session/$sessionId", directory)
            val request = Request.Builder().url(url).delete().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Erro ao excluir sessão (${response.code})")
                }
            }
        }

    suspend fun getMessages(
        baseUrl: String,
        sessionId: String,
        directory: String? = null
    ): List<ChatMessage> = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(baseUrl, "$prefix/session/$sessionId/message", directory)
        val body = executeGet(url).getOrThrow()
        parseMessages(body)
    }

    suspend fun sendPrompt(
        baseUrl: String,
        sessionId: String,
        text: String,
        mode: PromptMode,
        directory: String? = null
    ) = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        when (mode) {
            PromptMode.SHELL -> {
                val url = buildUrl(baseUrl, "$prefix/session/$sessionId/shell", directory)
                val payload = JSONObject().apply {
                    put("command", text)
                    put("agent", "build")
                }
                val res = executePostJson(url, payload.toString())
                if (res.isFailure) {
                    val fallbackUrl = buildUrl(baseUrl, "$prefix/session/$sessionId/command", directory)
                    val fallbackPayload = JSONObject().apply {
                        put("command", text)
                    }
                    executePostJson(fallbackUrl, fallbackPayload.toString()).getOrThrow()
                }
            }

            PromptMode.BUILD, PromptMode.PLAN -> {
                val asyncUrl = buildUrl(baseUrl, "$prefix/session/$sessionId/prompt_async", directory)
                val partsPayload = JSONObject().apply {
                    put("agent", mode.agentName)
                    put(
                        "parts",
                        JSONArray().put(
                            JSONObject().apply {
                                put("type", "text")
                                put("text", text)
                            }
                        )
                    )
                }
                val asyncRes = executePostJson(asyncUrl, partsPayload.toString())
                if (asyncRes.isFailure) {
                    val syncUrl = buildUrl(baseUrl, "$prefix/session/$sessionId/message", directory)
                    val syncRes = executePostJson(syncUrl, partsPayload.toString())
                    if (syncRes.isFailure) {
                        val legacyPayload = JSONObject().apply {
                            put("text", text)
                            put("agent", mode.agentName)
                        }
                        executePostJson(syncUrl, legacyPayload.toString()).getOrThrow()
                    }
                }
            }
        }
    }

    suspend fun abortSession(baseUrl: String, sessionId: String, directory: String? = null) =
        withContext(Dispatchers.IO) {
            val prefix = prefixFor(baseUrl)
            val url = buildUrl(baseUrl, "$prefix/session/$sessionId/abort", directory)
            executePostJson(url, "{}")
        }

    suspend fun listFiles(
        baseUrl: String,
        path: String = "",
        directory: String? = null
    ): List<RemoteFileNode> = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(
            baseUrl,
            "$prefix/file",
            directory = directory,
            extraParams = mapOf("path" to path)
        )
        val res = executeGet(url)
        if (res.isSuccess) {
            return@withContext parseFileNodes(res.getOrThrow())
        }
        throw res.exceptionOrNull() ?: IllegalStateException("Erro ao listar diretório.")
    }

    suspend fun getFileStatus(
        baseUrl: String,
        directory: String? = null
    ): List<RemoteFileNode> = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(baseUrl, "$prefix/file/status", directory)
        val body = executeGet(url).getOrThrow()
        parseFileStatus(body)
    }

    suspend fun findFiles(
        baseUrl: String,
        query: String,
        directory: String? = null
    ): List<RemoteFileNode> = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(
            baseUrl,
            "$prefix/find/file",
            directory = directory,
            extraParams = mapOf("query" to query)
        )
        val body = executeGet(url).getOrThrow()
        val trimmed = body.trim()
        if (!trimmed.startsWith("[")) return@withContext emptyList()
        val arr = JSONArray(trimmed)
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> add(
                        RemoteFileNode(
                            name = item.substringAfterLast('/').substringAfterLast('\\'),
                            path = item,
                            type = "file"
                        )
                    )
                    is JSONObject -> add(parseSingleFileNode(item))
                }
            }
        }
    }

    suspend fun readFileContent(
        baseUrl: String,
        path: String,
        directory: String? = null
    ): RemoteFileContent = withContext(Dispatchers.IO) {
        val prefix = prefixFor(baseUrl)
        val url = buildUrl(
            baseUrl,
            "$prefix/file/content",
            directory = directory,
            extraParams = mapOf("path" to path)
        )
        val request = Request.Builder().url(url).get().build()
        sseClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Erro ao baixar arquivo (${response.code})")
            }
            val contentType = response.header("Content-Type").orEmpty()
            val raw = response.body?.bytes() ?: ByteArray(0)
            val fileName = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "arquivo" }

            if (contentType.contains("application/json", ignoreCase = true) ||
                looksLikeJsonObject(raw)
            ) {
                val textBody = raw.toString(Charsets.UTF_8)
                val json = runCatching { JSONObject(textBody) }.getOrNull()
                if (json != null && (json.has("content") || json.has("type"))) {
                    val content = json.optString("content", "")
                    val encoding = json.optString("encoding", "utf-8")
                    val type = json.optString("type", "raw")
                    val isBase64 = encoding.equals("base64", ignoreCase = true) ||
                        type.equals("binary", ignoreCase = true)
                    val decodedBytes = if (isBase64) {
                        runCatching { Base64.decode(content, Base64.DEFAULT) }
                            .getOrElse { content.toByteArray(Charsets.UTF_8) }
                    } else {
                        content.toByteArray(Charsets.UTF_8)
                    }
                    val isBinary = isBase64 || isLikelyBinary(decodedBytes)
                    return@withContext RemoteFileContent(
                        path = path,
                        name = fileName,
                        content = if (isBinary) "[Arquivo binário • ${decodedBytes.size} bytes]" else content,
                        encoding = encoding,
                        isBinary = isBinary,
                        rawBytes = decodedBytes
                    )
                }
            }

            val binary = isLikelyBinary(raw)
            RemoteFileContent(
                path = path,
                name = fileName,
                content = if (binary) "[Arquivo binário • ${raw.size} bytes]" else raw.toString(Charsets.UTF_8),
                encoding = if (binary) "binary" else "utf-8",
                isBinary = binary,
                rawBytes = raw
            )
        }
    }

    fun subscribeEvents(baseUrl: String): Flow<String> = flow {
        val prefix = prefixFor(baseUrl)
        val eventPath = if (prefix.isNotEmpty()) "$prefix/event" else "/global/event"
        val url = buildUrl(baseUrl, eventPath)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .get()
            .build()

        runCatching {
            sseClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use
                val body = response.body ?: return@use
                BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("data:")) {
                            val data = line.removePrefix("data:").trim()
                            if (data.isNotBlank()) {
                                emit(data)
                            }
                        }
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private class NgrokTunnelException(message: String) : IllegalStateException(message)

    private fun executeGet(url: String): Result<String> = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val ngrokErr = response.header("ngrok-error-code").orEmpty()
            validateResponse(response.code, body, ngrokErr)
            body
        }
    }

    private fun executePostJson(url: String, jsonBody: String): Result<String> = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val ngrokErr = response.header("ngrok-error-code").orEmpty()
            validateResponse(response.code, body, ngrokErr)
            body
        }
    }

    private fun validateResponse(code: Int, body: String, ngrokErrorCode: String = "") {
        if (ngrokErrorCode.equals("ERR_NGROK_3200", ignoreCase = true) ||
            body.contains("ERR_NGROK_3200", ignoreCase = true)
        ) {
            throw NgrokTunnelException(
                "Link do ngrok offline (ERR_NGROK_3200). O túnel foi fechado ou a URL mudou — confira o terminal do ngrok no PC."
            )
        }
        if (ngrokErrorCode.isNotBlank() ||
            body.contains("ERR_NGROK", ignoreCase = true) ||
            ((code == 502 || code == 404) && body.contains("ngrok", ignoreCase = true))
        ) {
            val codeTag = ngrokErrorCode.ifBlank { "HTTP $code" }
            throw NgrokTunnelException(
                "Túnel ngrok ativo, mas não encontrou o OpenCode no PC ($codeTag). Confira se 'opencode serve --port 4096' está rodando."
            )
        }
        if (body.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true) &&
            body.contains("ngrok", ignoreCase = true)
        ) {
            throw NgrokTunnelException("O ngrok retornou página HTML de aviso. Verifique a URL do túnel.")
        }
        if (code !in 200..299) {
            val detail = runCatching {
                JSONObject(body).optString("message")
                    .ifBlank { JSONObject(body).optString("error") }
            }.getOrNull().orEmpty()
            throw IllegalStateException(
                if (detail.isNotBlank()) "Erro HTTP $code: $detail" else "Erro HTTP $code do servidor"
            )
        }
    }

    private fun buildUrl(
        baseUrl: String,
        path: String,
        directory: String? = null,
        extraParams: Map<String, String> = emptyMap()
    ): String {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val parsed = (cleanBase + path).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL inválida: $cleanBase$path")
        val builder = parsed.newBuilder()
        if (!directory.isNullOrBlank()) {
            builder.addQueryParameter("directory", directory)
        }
        extraParams.forEach { (k, v) ->
            builder.addQueryParameter(k, v)
        }
        return builder.build().toString()
    }

    private fun parseSessions(raw: String): List<OpenCodeSession> {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return emptyList()
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("sessions") ?: obj.optJSONArray("data") ?: JSONArray()
        }
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(parseSingleSession(obj))
            }
        }.sortedByDescending { maxOf(it.updatedAt, it.createdAt) }
    }

    private fun parseSingleSession(obj: JSONObject): OpenCodeSession {
        val timeObj = obj.optJSONObject("time")
        val createdAt = timeObj?.optLong("created") ?: obj.optLong("createdAt", 0L)
        val updatedAt = timeObj?.optLong("updated") ?: obj.optLong("updatedAt", createdAt)
        val id = obj.optString("id")
        val title = obj.optString("title").ifBlank { "Sessão ${id.takeLast(6)}" }
        return OpenCodeSession(
            id = id,
            title = title,
            directory = obj.optString("directory").takeIf { it.isNotBlank() },
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private fun parseMessages(raw: String): List<ChatMessage> {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed == "[]") return emptyList()
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("messages") ?: obj.optJSONArray("data") ?: JSONArray()
        }

        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val info = item.optJSONObject("info") ?: item
                val id = info.optString("id", "msg_$i")
                val role = info.optString("role", "assistant")
                val timeObj = info.optJSONObject("time")
                val timestamp = timeObj?.optLong("created")
                    ?: info.optLong("timestamp", System.currentTimeMillis())
                val isCompleted = timeObj?.has("completed") != false

                val partsArray = item.optJSONArray("parts")
                    ?: item.optJSONArray("content")
                    ?: JSONArray()
                val parts = parseMessageParts(partsArray)
                if (parts.isNotEmpty()) {
                    add(
                        ChatMessage(
                            id = id,
                            role = role,
                            parts = parts,
                            timestamp = timestamp,
                            isStreaming = role == "assistant" && !isCompleted
                        )
                    )
                }
            }
        }
    }

    private fun parseMessageParts(arr: JSONArray): List<MessagePart> {
        return buildList {
            for (i in 0 until arr.length()) {
                val part = arr.optJSONObject(i) ?: continue
                val type = part.optString("type", "text")
                when (type) {
                    "text" -> {
                        val text = part.optString("text", "")
                        if (text.isNotBlank()) add(MessagePart.TextPart(text))
                    }
                    "reasoning", "thinking" -> {
                        val text = part.optString("text", "")
                        if (text.isNotBlank()) add(MessagePart.ReasoningPart(text))
                    }
                    "tool", "tool_use", "tool-invocation" -> {
                        val toolName = part.optString("tool")
                            .ifBlank { part.optString("name", "tool") }
                        val stateObj = part.optJSONObject("state")
                        val status = stateObj?.optString("status")
                            ?: part.optString("status", "completed")
                        val inputObj = stateObj?.optJSONObject("input")
                            ?: part.optJSONObject("input")
                        val inputSummary = extractInputSummary(inputObj, part)
                        val outputSummary = stateObj?.optString("output")
                            ?.ifBlank { stateObj.optString("error") }
                            ?: part.optString("output", "")
                        val filePath = extractFilePath(inputObj)
                        add(
                            MessagePart.ToolPart(
                                id = part.optString("id", "tool_$i"),
                                toolName = toolName,
                                status = status,
                                inputSummary = inputSummary,
                                outputSummary = outputSummary.take(800),
                                filePath = filePath
                            )
                        )
                    }
                    "step-start", "step-finish" -> {
                        // Internal step markers ignored for clean UI
                    }
                    else -> {
                        val text = part.optString("text", "")
                        if (text.isNotBlank()) add(MessagePart.TextPart(text))
                    }
                }
            }
        }
    }

    private fun extractInputSummary(inputObj: JSONObject?, part: JSONObject): String {
        if (inputObj == null) return part.optString("title", "")
        val command = inputObj.optString("command")
        if (command.isNotBlank()) return command
        val filePath = extractFilePath(inputObj)
        if (!filePath.isNullOrBlank()) return filePath
        val pattern = inputObj.optString("pattern")
        if (pattern.isNotBlank()) return pattern
        return inputObj.toString().take(180)
    }

    private fun extractFilePath(inputObj: JSONObject?): String? {
        if (inputObj == null) return null
        val candidates = listOf("filePath", "file_path", "path", "target_file", "filename")
        for (key in candidates) {
            val value = inputObj.optString(key)
            if (value.isNotBlank()) return value
        }
        return null
    }

    private fun parseFileNodes(raw: String): List<RemoteFileNode> {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed == "[]") return emptyList()
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("files") ?: obj.optJSONArray("data") ?: JSONArray()
        }
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(parseSingleFileNode(obj))
            }
        }.sortedWith(
            compareByDescending<RemoteFileNode> { it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun parseSingleFileNode(obj: JSONObject): RemoteFileNode {
        val path = obj.optString("path")
        val name = obj.optString("name")
            .ifBlank { path.substringAfterLast('/').substringAfterLast('\\') }
        val type = obj.optString("type", "file")
        val size = if (obj.has("size") && !obj.isNull("size")) obj.optLong("size") else null
        val modified = if (obj.has("modified") && !obj.isNull("modified")) obj.optLong("modified") else null
        return RemoteFileNode(
            name = name,
            path = path.ifBlank { name },
            type = type,
            size = size,
            modified = modified
        )
    }

    private fun parseFileStatus(raw: String): List<RemoteFileNode> {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed == "[]") return emptyList()
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val path = obj.optString("path")
                if (path.isBlank()) continue
                val status = obj.optString("status", "modified")
                add(
                    RemoteFileNode(
                        name = path.substringAfterLast('/').substringAfterLast('\\'),
                        path = path,
                        type = "file",
                        statusLabel = status
                    )
                )
            }
        }
    }

    private fun looksLikeJsonObject(bytes: ByteArray): Boolean {
        for (b in bytes) {
            val c = b.toInt().toChar()
            if (!c.isWhitespace()) {
                return c == '{'
            }
        }
        return false
    }

    private fun isLikelyBinary(bytes: ByteArray): Boolean {
        val sampleSize = minOf(bytes.size, 1024)
        if (sampleSize == 0) return false
        var controlCount = 0
        for (i in 0 until sampleSize) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
                controlCount++
            }
        }
        return controlCount > sampleSize * 0.15
    }
}

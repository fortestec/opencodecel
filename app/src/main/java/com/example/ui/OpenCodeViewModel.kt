package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ConnectionPreferences
import com.example.data.local.DeviceFileSaver
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionStatus
import com.example.data.model.DownloadRecord
import com.example.data.model.FileTabMode
import com.example.data.model.OpenCodeSession
import com.example.data.model.PromptMode
import com.example.data.model.RemoteFileContent
import com.example.data.model.RemoteFileNode
import com.example.data.model.SavedTunnel
import com.example.data.remote.OpenCodeApiClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab {
    CONNECT,
    OPENCODE,
    FILES
}

data class OpenCodeUiState(
    val activeTab: AppTab = AppTab.CONNECT,
    val ngrokUrlInput: String = "",
    val connectionStatus: ConnectionStatus = ConnectionStatus.Disconnected,
    val recentTunnels: List<SavedTunnel> = emptyList(),
    val directoryOverride: String? = null,
    val isDarkTheme: Boolean = true,

    // Sessions & Chat
    val sessions: List<OpenCodeSession> = emptyList(),
    val activeSessionId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val promptInput: String = "",
    val promptMode: PromptMode = PromptMode.BUILD,
    val isLoadingSessions: Boolean = false,
    val isLoadingMessages: Boolean = false,
    val isGenerating: Boolean = false,

    // Files & Downloads
    val fileTabMode: FileTabMode = FileTabMode.BROWSE,
    val currentPath: String = "",
    val files: List<RemoteFileNode> = emptyList(),
    val generatedFiles: List<RemoteFileNode> = emptyList(),
    val fileSearchQuery: String = "",
    val searchResults: List<RemoteFileNode>? = null,
    val isLoadingFiles: Boolean = false,
    val filesError: String? = null,

    // File Viewer & Downloading
    val previewFile: RemoteFileContent? = null,
    val isLoadingPreview: Boolean = false,
    val downloadingPaths: Set<String> = emptySet(),
    val downloadHistory: List<DownloadRecord> = emptyList(),
    val pendingSafBytes: ByteArray? = null,

    // Feedback
    val snackbarMessage: String? = null
)

class OpenCodeViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = ConnectionPreferences(application.applicationContext)
    private val api = OpenCodeApiClient()

    private val _uiState = MutableStateFlow(OpenCodeUiState())
    val uiState: StateFlow<OpenCodeUiState> = _uiState.asStateFlow()

    private var sseJob: Job? = null
    private var pollingJob: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            prefs.recentTunnels.collect { tunnels ->
                _uiState.update { it.copy(recentTunnels = tunnels) }
            }
        }
        viewModelScope.launch {
            prefs.isDarkTheme.collect { dark ->
                _uiState.update { it.copy(isDarkTheme = dark) }
            }
        }
        viewModelScope.launch {
            val savedUrl = prefs.activeUrl.first()
            val savedDir = prefs.customDirectory.first()
            _uiState.update {
                it.copy(
                    ngrokUrlInput = savedUrl,
                    directoryOverride = savedDir
                )
            }
            if (savedUrl.isNotBlank()) {
                connect(savedUrl, autoJumpTab = false)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        val connected = _uiState.value.connectionStatus as? ConnectionStatus.Connected ?: return
        if (tab == AppTab.FILES && _uiState.value.files.isEmpty()) {
            loadFiles(connected.baseUrl, _uiState.value.currentPath)
            loadGeneratedFiles(connected.baseUrl)
        } else if (tab == AppTab.OPENCODE && _uiState.value.sessions.isEmpty()) {
            loadSessions(connected.baseUrl)
        }
    }

    fun onNgrokUrlChanged(value: String) {
        _uiState.update { it.copy(ngrokUrlInput = value) }
    }

    fun toggleTheme() {
        val next = !_uiState.value.isDarkTheme
        viewModelScope.launch {
            prefs.setDarkTheme(next)
        }
    }

    fun connect(urlOverride: String? = null, autoJumpTab: Boolean = true) {
        val rawUrl = (urlOverride ?: _uiState.value.ngrokUrlInput).trim()
        if (rawUrl.isBlank()) {
            _uiState.update {
                it.copy(
                    connectionStatus = ConnectionStatus.Error("Cole a URL do ngrok antes de conectar.")
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    ngrokUrlInput = rawUrl,
                    connectionStatus = ConnectionStatus.Connecting
                )
            }
            runCatching {
                api.testConnection(rawUrl, _uiState.value.directoryOverride)
            }.onSuccess { connected ->
                prefs.saveConnection(connected.baseUrl, connected.directory.substringAfterLast('/').substringAfterLast('\\'))
                _uiState.update {
                    it.copy(
                        ngrokUrlInput = connected.baseUrl,
                        connectionStatus = connected,
                        activeTab = if (autoJumpTab) AppTab.OPENCODE else it.activeTab,
                        snackbarMessage = "Conectado ao OpenCode no PC!"
                    )
                }
                startEventStream(connected.baseUrl)
                loadSessions(connected.baseUrl)
                loadFiles(connected.baseUrl, "")
                loadGeneratedFiles(connected.baseUrl)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        connectionStatus = ConnectionStatus.Error(
                            err.message ?: "Não foi possível conectar ao PC via ngrok."
                        )
                    )
                }
            }
        }
    }

    fun disconnect() {
        sseJob?.cancel()
        pollingJob?.cancel()
        _uiState.update {
            it.copy(
                connectionStatus = ConnectionStatus.Disconnected,
                sessions = emptyList(),
                activeSessionId = null,
                messages = emptyList(),
                files = emptyList(),
                generatedFiles = emptyList(),
                isGenerating = false
            )
        }
    }

    fun removeSavedTunnel(url: String) {
        viewModelScope.launch {
            prefs.removeSavedTunnel(url)
        }
    }

    fun setDirectoryOverride(newDirectory: String?) {
        val clean = newDirectory?.trim()?.takeIf { it.isNotBlank() }
        viewModelScope.launch {
            prefs.saveCustomDirectory(clean)
            _uiState.update {
                it.copy(
                    directoryOverride = clean,
                    currentPath = "",
                    searchResults = null,
                    fileSearchQuery = ""
                )
            }
            val connected = _uiState.value.connectionStatus as? ConnectionStatus.Connected
            if (connected != null) {
                loadFiles(connected.baseUrl, "")
                loadGeneratedFiles(connected.baseUrl)
            }
        }
    }

    private fun startEventStream(baseUrl: String) {
        sseJob?.cancel()
        sseJob = viewModelScope.launch {
            api.subscribeEvents(baseUrl).collect { eventJson ->
                val sessionId = _uiState.value.activeSessionId
                if (sessionId != null && eventJson.contains(sessionId)) {
                    refreshActiveMessagesQuietly(baseUrl, sessionId)
                }
                if (eventJson.contains("file.edited") ||
                    eventJson.contains("file.watcher") ||
                    eventJson.contains("session.idle")
                ) {
                    loadGeneratedFiles(baseUrl)
                    if (eventJson.contains("session.idle")) {
                        _uiState.update { it.copy(isGenerating = false) }
                    }
                }
            }
        }
    }

    fun loadSessions(baseUrlOverride: String? = null) {
        val baseUrl = baseUrlOverride
            ?: (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl
            ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSessions = true) }
            runCatching {
                api.listSessions(baseUrl, _uiState.value.directoryOverride)
            }.onSuccess { sessions ->
                val savedSessionId = prefs.lastSessionId.first()
                val currentActive = _uiState.value.activeSessionId
                val nextSessionId = when {
                    currentActive != null && sessions.any { it.id == currentActive } -> currentActive
                    savedSessionId != null && sessions.any { it.id == savedSessionId } -> savedSessionId
                    else -> sessions.firstOrNull()?.id
                }
                _uiState.update {
                    it.copy(
                        sessions = sessions,
                        activeSessionId = nextSessionId,
                        isLoadingSessions = false
                    )
                }
                if (nextSessionId != null) {
                    selectSession(nextSessionId)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingSessions = false,
                        snackbarMessage = err.message ?: "Erro ao listar sessões"
                    )
                }
            }
        }
    }

    fun createNewSession(title: String? = null) {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSessions = true) }
            runCatching {
                api.createSession(baseUrl, title, _uiState.value.directoryOverride)
            }.onSuccess { created ->
                prefs.saveLastSessionId(created.id)
                _uiState.update {
                    it.copy(
                        sessions = listOf(created) + it.sessions,
                        activeSessionId = created.id,
                        messages = emptyList(),
                        isLoadingSessions = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingSessions = false,
                        snackbarMessage = err.message ?: "Falha ao criar sessão"
                    )
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        viewModelScope.launch {
            prefs.saveLastSessionId(sessionId)
            _uiState.update {
                it.copy(
                    activeSessionId = sessionId,
                    isLoadingMessages = true
                )
            }
            runCatching {
                api.getMessages(baseUrl, sessionId, _uiState.value.directoryOverride)
            }.onSuccess { msgs ->
                _uiState.update {
                    it.copy(
                        messages = msgs,
                        isLoadingMessages = false,
                        isGenerating = msgs.lastOrNull()?.isStreaming == true
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingMessages = false,
                        snackbarMessage = err.message ?: "Erro ao carregar mensagens"
                    )
                }
            }
        }
    }

    fun deleteSession(sessionId: String) {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        viewModelScope.launch {
            runCatching {
                api.deleteSession(baseUrl, sessionId, _uiState.value.directoryOverride)
            }.onSuccess {
                val remaining = _uiState.value.sessions.filterNot { it.id == sessionId }
                val nextId = if (_uiState.value.activeSessionId == sessionId) {
                    remaining.firstOrNull()?.id
                } else {
                    _uiState.value.activeSessionId
                }
                _uiState.update {
                    it.copy(
                        sessions = remaining,
                        activeSessionId = nextId,
                        messages = if (nextId == null) emptyList() else it.messages,
                        snackbarMessage = "Sessão removida"
                    )
                }
                if (nextId != null && nextId != _uiState.value.activeSessionId) {
                    selectSession(nextId)
                } else if (nextId != null) {
                    refreshActiveMessagesQuietly(baseUrl, nextId)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(snackbarMessage = err.message ?: "Erro ao remover sessão")
                }
            }
        }
    }

    fun onPromptChanged(text: String) {
        _uiState.update { it.copy(promptInput = text) }
    }

    fun setPromptMode(mode: PromptMode) {
        _uiState.update { it.copy(promptMode = mode) }
    }

    fun sendPrompt() {
        val text = _uiState.value.promptInput.trim()
        val connected = _uiState.value.connectionStatus as? ConnectionStatus.Connected ?: return
        if (text.isBlank()) return

        val mode = _uiState.value.promptMode
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    promptInput = "",
                    isGenerating = true
                )
            }

            // Ensure an active session exists
            var sessionId = _uiState.value.activeSessionId
            if (sessionId == null) {
                val created = runCatching {
                    api.createSession(
                        connected.baseUrl,
                        text.take(36),
                        _uiState.value.directoryOverride
                    )
                }.getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            promptInput = text,
                            snackbarMessage = err.message ?: "Erro ao iniciar sessão"
                        )
                    }
                    return@launch
                }
                sessionId = created.id
                prefs.saveLastSessionId(sessionId)
                _uiState.update {
                    it.copy(
                        sessions = listOf(created) + it.sessions,
                        activeSessionId = sessionId
                    )
                }
            }

            runCatching {
                api.sendPrompt(
                    baseUrl = connected.baseUrl,
                    sessionId = sessionId,
                    text = text,
                    mode = mode,
                    directory = _uiState.value.directoryOverride
                )
            }.onSuccess {
                refreshActiveMessagesQuietly(connected.baseUrl, sessionId)
                startShortPolling(connected.baseUrl, sessionId)
                loadGeneratedFiles(connected.baseUrl)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        snackbarMessage = err.message ?: "Falha ao enviar comando"
                    )
                }
            }
        }
    }

    private fun startShortPolling(baseUrl: String, sessionId: String) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            var stableCount = 0
            var lastSnapshot = ""
            repeat(40) {
                delay(1500L)
                if (_uiState.value.activeSessionId != sessionId) return@launch
                val msgs = runCatching {
                    api.getMessages(baseUrl, sessionId, _uiState.value.directoryOverride)
                }.getOrNull() ?: return@repeat

                _uiState.update { it.copy(messages = msgs) }
                val snapshot = msgs.lastOrNull()?.parts?.toString().orEmpty()
                val stillStreaming = msgs.lastOrNull()?.isStreaming == true
                if (!stillStreaming && snapshot == lastSnapshot && msgs.isNotEmpty()) {
                    stableCount++
                    if (stableCount >= 2) {
                        _uiState.update { it.copy(isGenerating = false) }
                        loadGeneratedFiles(baseUrl)
                        loadFiles(baseUrl, _uiState.value.currentPath)
                        return@launch
                    }
                } else {
                    stableCount = 0
                }
                lastSnapshot = snapshot
            }
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    fun abortGeneration() {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        val sessionId = _uiState.value.activeSessionId ?: return
        viewModelScope.launch {
            api.abortSession(baseUrl, sessionId, _uiState.value.directoryOverride)
            pollingJob?.cancel()
            _uiState.update {
                it.copy(
                    isGenerating = false,
                    snackbarMessage = "Execução interrompida"
                )
            }
            refreshActiveMessagesQuietly(baseUrl, sessionId)
        }
    }

    private suspend fun refreshActiveMessagesQuietly(baseUrl: String, sessionId: String) {
        runCatching {
            api.getMessages(baseUrl, sessionId, _uiState.value.directoryOverride)
        }.onSuccess { msgs ->
            if (_uiState.value.activeSessionId == sessionId) {
                _uiState.update {
                    it.copy(
                        messages = msgs,
                        isGenerating = msgs.lastOrNull()?.isStreaming == true || it.isGenerating
                    )
                }
            }
        }
    }

    // --- File Browser & Downloads ---

    fun setFileTabMode(mode: FileTabMode) {
        _uiState.update { it.copy(fileTabMode = mode) }
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        if (mode == FileTabMode.GENERATED) {
            loadGeneratedFiles(baseUrl)
        } else {
            loadFiles(baseUrl, _uiState.value.currentPath)
        }
    }

    fun loadFiles(baseUrlOverride: String? = null, path: String = _uiState.value.currentPath) {
        val baseUrl = baseUrlOverride
            ?: (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl
            ?: return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    currentPath = path,
                    isLoadingFiles = true,
                    filesError = null
                )
            }
            runCatching {
                api.listFiles(baseUrl, path, _uiState.value.directoryOverride)
            }.onSuccess { list ->
                _uiState.update {
                    it.copy(
                        files = list,
                        isLoadingFiles = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingFiles = false,
                        filesError = err.message ?: "Não foi possível listar o diretório"
                    )
                }
            }
        }
    }

    fun loadGeneratedFiles(baseUrlOverride: String? = null) {
        val baseUrl = baseUrlOverride
            ?: (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl
            ?: return

        viewModelScope.launch {
            runCatching {
                api.getFileStatus(baseUrl, _uiState.value.directoryOverride)
            }.onSuccess { list ->
                _uiState.update { it.copy(generatedFiles = list) }
            }
        }
    }

    fun navigateUpDirectory(): Boolean {
        val current = _uiState.value.currentPath.trimEnd('/', '\\')
        if (current.isBlank()) return false
        val normalized = current.replace('\\', '/')
        val parent = if ('/' in normalized) normalized.substringBeforeLast('/') else ""
        loadFiles(path = parent)
        return true
    }

    fun onFileSearchChanged(query: String) {
        _uiState.update { it.copy(fileSearchQuery = query) }
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(searchResults = null) }
            return
        }
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        searchJob = viewModelScope.launch {
            delay(320L)
            _uiState.update { it.copy(isLoadingFiles = true) }
            runCatching {
                api.findFiles(baseUrl, trimmed, _uiState.value.directoryOverride)
            }.onSuccess { results ->
                _uiState.update {
                    it.copy(
                        searchResults = results,
                        isLoadingFiles = false
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingFiles = false) }
            }
        }
    }

    fun openFilePreview(remotePath: String) {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPreview = true) }
            runCatching {
                api.readFileContent(baseUrl, remotePath, _uiState.value.directoryOverride)
            }.onSuccess { content ->
                _uiState.update {
                    it.copy(
                        previewFile = content,
                        isLoadingPreview = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingPreview = false,
                        snackbarMessage = err.message ?: "Erro ao abrir arquivo"
                    )
                }
            }
        }
    }

    fun closeFilePreview() {
        _uiState.update { it.copy(previewFile = null) }
    }

    fun downloadFile(remotePath: String) {
        val baseUrl = (_uiState.value.connectionStatus as? ConnectionStatus.Connected)?.baseUrl ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(downloadingPaths = it.downloadingPaths + remotePath) }
            runCatching {
                val preview = _uiState.value.previewFile
                val fileContent = if (preview != null && preview.path == remotePath) {
                    preview
                } else {
                    api.readFileContent(baseUrl, remotePath, _uiState.value.directoryOverride)
                }
                DeviceFileSaver.saveToDownloads(
                    context = getApplication(),
                    fileName = fileContent.name,
                    remotePath = remotePath,
                    bytes = fileContent.rawBytes
                ).getOrThrow()
            }.onSuccess { record ->
                _uiState.update {
                    it.copy(
                        downloadingPaths = it.downloadingPaths - remotePath,
                        downloadHistory = listOf(record) + it.downloadHistory.take(15),
                        snackbarMessage = "Salvo em ${record.savedLocation}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        downloadingPaths = it.downloadingPaths - remotePath,
                        snackbarMessage = err.message ?: "Falha no download"
                    )
                }
            }
        }
    }

    fun savePreviewToUri(uri: Uri) {
        val bytes = _uiState.value.previewFile?.rawBytes ?: return
        viewModelScope.launch {
            DeviceFileSaver.writeToUri(getApplication(), uri, bytes)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Arquivo salvo no local escolhido!") }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = err.message ?: "Erro ao salvar arquivo")
                    }
                }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        sseJob?.cancel()
        pollingJob?.cancel()
        searchJob?.cancel()
    }
}

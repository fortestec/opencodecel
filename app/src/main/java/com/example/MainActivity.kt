package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.DeviceFileSaver
import com.example.data.model.ConnectionStatus
import com.example.data.model.DownloadRecord
import com.example.ui.AppTab
import com.example.ui.OpenCodeViewModel
import com.example.ui.screens.ConnectScreen
import com.example.ui.screens.FilePreviewOverlay
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.OpenCodeRemoteTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: OpenCodeViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            OpenCodeRemoteTheme(darkTheme = uiState.isDarkTheme) {
                OpenCodeRemoteApp(
                    viewModel = viewModel,
                    uiState = uiState
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenCodeRemoteApp(
    viewModel: OpenCodeViewModel,
    uiState: com.example.ui.OpenCodeUiState
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var localToastMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    LaunchedEffect(localToastMessage) {
        val msg = localToastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            localToastMessage = null
        }
    }

    // Back from secondary tabs returns to Connect tab
    BackHandler(enabled = uiState.previewFile == null && uiState.activeTab != AppTab.CONNECT) {
        viewModel.selectTab(AppTab.CONNECT)
    }

    val openDownloadedRecord: (DownloadRecord) -> Unit = { record ->
        val uri = Uri.parse(record.savedUriString)
        val mime = DeviceFileSaver.guessMimeType(record.fileName)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(viewIntent)
        }.onFailure {
            scope.launch {
                snackbarHostState.showSnackbar("Salvo em ${record.savedLocation}")
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "OpenCode PC",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                ConnectionBadge(status = uiState.connectionStatus)
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.toggleTheme() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("toggle_theme_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.isDarkTheme) Icons.Default.LightMode
                                    else Icons.Default.DarkMode,
                                    contentDescription = "Alternar tema claro/escuro"
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            NavigationBarItem(
                                selected = uiState.activeTab == AppTab.CONNECT,
                                onClick = { viewModel.selectTab(AppTab.CONNECT) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.CONNECT)
                                            Icons.Filled.Hub else Icons.Outlined.Hub,
                                        contentDescription = "Conexão"
                                    )
                                },
                                label = { Text("Conexão") },
                                modifier = Modifier.testTag("nav_connect")
                            )
                            NavigationBarItem(
                                selected = uiState.activeTab == AppTab.OPENCODE,
                                onClick = { viewModel.selectTab(AppTab.OPENCODE) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.OPENCODE)
                                            Icons.Filled.Terminal else Icons.Outlined.Terminal,
                                        contentDescription = "OpenCode"
                                    )
                                },
                                label = { Text("OpenCode") },
                                modifier = Modifier.testTag("nav_opencode")
                            )
                            NavigationBarItem(
                                selected = uiState.activeTab == AppTab.FILES,
                                onClick = { viewModel.selectTab(AppTab.FILES) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.FILES)
                                            Icons.Filled.FolderOpen else Icons.Outlined.FolderOpen,
                                        contentDescription = "Arquivos"
                                    )
                                },
                                label = { Text("Arquivos") },
                                modifier = Modifier.testTag("nav_files")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            NavigationRailItem(
                                selected = uiState.activeTab == AppTab.CONNECT,
                                onClick = { viewModel.selectTab(AppTab.CONNECT) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.CONNECT)
                                            Icons.Filled.Hub else Icons.Outlined.Hub,
                                        contentDescription = "Conexão"
                                    )
                                },
                                label = { Text("Conexão") }
                            )
                            NavigationRailItem(
                                selected = uiState.activeTab == AppTab.OPENCODE,
                                onClick = { viewModel.selectTab(AppTab.OPENCODE) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.OPENCODE)
                                            Icons.Filled.Terminal else Icons.Outlined.Terminal,
                                        contentDescription = "OpenCode"
                                    )
                                },
                                label = { Text("OpenCode") }
                            )
                            NavigationRailItem(
                                selected = uiState.activeTab == AppTab.FILES,
                                onClick = { viewModel.selectTab(AppTab.FILES) },
                                icon = {
                                    Icon(
                                        imageVector = if (uiState.activeTab == AppTab.FILES)
                                            Icons.Filled.FolderOpen else Icons.Outlined.FolderOpen,
                                        contentDescription = "Arquivos"
                                    )
                                },
                                label = { Text("Arquivos") }
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when (uiState.activeTab) {
                            AppTab.CONNECT -> ConnectScreen(
                                uiState = uiState,
                                onUrlChange = viewModel::onNgrokUrlChanged,
                                onConnectClick = { url -> viewModel.connect(url) },
                                onDisconnectClick = viewModel::disconnect,
                                onRemoveSavedTunnel = viewModel::removeSavedTunnel,
                                onOpenWorkspace = { viewModel.selectTab(AppTab.OPENCODE) },
                                onOpenFiles = { viewModel.selectTab(AppTab.FILES) },
                                onShowMessage = { localToastMessage = it }
                            )

                            AppTab.OPENCODE -> WorkspaceScreen(
                                uiState = uiState,
                                onPromptChange = viewModel::onPromptChanged,
                                onModeChange = viewModel::setPromptMode,
                                onSendPrompt = viewModel::sendPrompt,
                                onAbort = viewModel::abortGeneration,
                                onSelectSession = viewModel::selectSession,
                                onCreateSession = viewModel::createNewSession,
                                onDeleteSession = viewModel::deleteSession,
                                onRefreshSessions = { viewModel.loadSessions() },
                                onOpenFilePreview = viewModel::openFilePreview,
                                onDownloadFile = viewModel::downloadFile,
                                onGoConnect = { viewModel.selectTab(AppTab.CONNECT) },
                                onShowMessage = { localToastMessage = it }
                            )

                            AppTab.FILES -> FilesScreen(
                                uiState = uiState,
                                onSetFileTabMode = viewModel::setFileTabMode,
                                onNavigateDirectory = { dir -> viewModel.loadFiles(path = dir) },
                                onNavigateUp = viewModel::navigateUpDirectory,
                                onChangeRootDirectory = viewModel::setDirectoryOverride,
                                onSearchQueryChange = viewModel::onFileSearchChanged,
                                onRefreshFiles = {
                                    viewModel.loadFiles()
                                    viewModel.loadGeneratedFiles()
                                },
                                onOpenFilePreview = viewModel::openFilePreview,
                                onDownloadFile = viewModel::downloadFile,
                                onOpenDownloadedRecord = openDownloadedRecord,
                                onGoConnect = { viewModel.selectTab(AppTab.CONNECT) }
                            )
                        }
                    }
                }
            }
        }

        // Full-screen File Preview & Download Overlay
        uiState.previewFile?.let { file ->
            FilePreviewOverlay(
                file = file,
                isDownloading = file.path in uiState.downloadingPaths,
                onClose = viewModel::closeFilePreview,
                onDownloadToDownloads = { viewModel.downloadFile(file.path) },
                onSaveToSafUri = viewModel::savePreviewToUri,
                onShowMessage = { localToastMessage = it }
            )
        }
    }
}

@Composable
private fun ConnectionBadge(status: ConnectionStatus) {
    val (label, dotColor, bgColor) = when (status) {
        is ConnectionStatus.Connected -> Triple(
            "Online",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        )
        is ConnectionStatus.Connecting -> Triple(
            "Conectando",
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        )
        is ConnectionStatus.Error -> Triple(
            "Erro",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        )
        ConnectionStatus.Disconnected -> Triple(
            "Offline",
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(50)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ConnectionStatus
import com.example.data.model.DownloadRecord
import com.example.data.model.FileTabMode
import com.example.data.model.RemoteFileNode
import com.example.ui.OpenCodeUiState
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun FilesScreen(
    uiState: OpenCodeUiState,
    onSetFileTabMode: (FileTabMode) -> Unit,
    onNavigateDirectory: (String) -> Unit,
    onNavigateUp: () -> Boolean,
    onChangeRootDirectory: (String?) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRefreshFiles: () -> Unit,
    onOpenFilePreview: (String) -> Unit,
    onDownloadFile: (String) -> Unit,
    onOpenDownloadedRecord: (DownloadRecord) -> Unit,
    onGoConnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val connected = uiState.connectionStatus as? ConnectionStatus.Connected
    if (connected == null) {
        DisconnectedPlaceholder(
            title = "Conecte-se para explorar o PC",
            subtitle = "Depois de conectar via ngrok, você poderá navegar pelos diretórios do seu computador e baixar qualquer arquivo gerado pelo OpenCode.",
            onGoConnect = onGoConnect,
            modifier = modifier
        )
        return
    }

    // Handle Android Back button inside nested subdirectories
    BackHandler(enabled = uiState.previewFile == null && uiState.currentPath.isNotBlank() && uiState.fileTabMode == FileTabMode.BROWSE) {
        onNavigateUp()
    }

    var showRootDialog by remember { mutableStateOf(false) }
    var customRootInput by remember(uiState.directoryOverride, connected.directory) {
        mutableStateOf(uiState.directoryOverride ?: connected.directory)
    }

    val displayedFiles = when {
        uiState.searchResults != null -> uiState.searchResults
        uiState.fileTabMode == FileTabMode.GENERATED -> uiState.generatedFiles
        else -> uiState.files
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
        ) {
            // Controls Header
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Sub-mode switcher + Root button + Refresh
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = uiState.fileTabMode == FileTabMode.BROWSE,
                                onClick = { onSetFileTabMode(FileTabMode.BROWSE) },
                                label = { Text("Diretórios") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("files_tab_browse")
                            )
                            FilterChip(
                                selected = uiState.fileTabMode == FileTabMode.GENERATED,
                                onClick = { onSetFileTabMode(FileTabMode.GENERATED) },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text("Gerados")
                                        if (uiState.generatedFiles.isNotEmpty()) {
                                            Badge {
                                                Text(uiState.generatedFiles.size.toString())
                                            }
                                        }
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("files_tab_generated")
                            )
                        }

                        Row {
                            IconButton(
                                onClick = { showRootDialog = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("change_root_dir_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DriveFileMove,
                                    contentDescription = "Mudar pasta raiz no PC",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                            IconButton(
                                onClick = onRefreshFiles,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Atualizar arquivos"
                                )
                            }
                        }
                    }

                    // Search bar
                    OutlinedTextField(
                        value = uiState.fileSearchQuery,
                        onValueChange = onSearchQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("file_search_input"),
                        placeholder = { Text("Buscar arquivo pelo nome no PC...") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Search, contentDescription = null)
                        },
                        trailingIcon = {
                            if (uiState.fileSearchQuery.isNotBlank()) {
                                IconButton(onClick = { onSearchQueryChange("") }) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = "Limpar busca"
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                        )
                    )

                    // Breadcrumb bar when browsing
                    if (uiState.fileTabMode == FileTabMode.BROWSE && uiState.searchResults == null) {
                        DirectoryBreadcrumbs(
                            rootLabel = (uiState.directoryOverride ?: connected.directory)
                                .ifBlank { "PC" }
                                .substringAfterLast('/')
                                .substringAfterLast('\\')
                                .ifBlank { "/" },
                            currentPath = uiState.currentPath,
                            onNavigate = onNavigateDirectory,
                            onNavigateUp = { onNavigateUp() }
                        )
                    }
                }
            }

            // Recent Downloads Strip
            if (uiState.downloadHistory.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f))
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = "Baixados neste aparelho (Downloads/OpenCode)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(uiState.downloadHistory, key = { "${it.remotePath}_${it.timestamp}" }) { record ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenDownloadedRecord(record) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = record.fileName,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // File List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (uiState.isLoadingFiles && displayedFiles.isEmpty()) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else if (uiState.filesError != null && displayedFiles.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = uiState.filesError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = onRefreshFiles) {
                            Text("Tentar novamente")
                        }
                    }
                } else if (displayedFiles.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = if (uiState.fileTabMode == FileTabMode.GENERATED)
                                "Nenhum arquivo novo/modificado detectado ainda"
                            else "Diretório vazio",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Quando o OpenCode gerar ou editar arquivos no PC, eles aparecerão aqui para download imediato.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayedFiles, key = { "${it.type}_${it.path}" }) { node ->
                            RemoteFileRow(
                                node = node,
                                isDownloading = node.path in uiState.downloadingPaths,
                                onClick = {
                                    if (node.isDirectory) {
                                        onNavigateDirectory(node.path)
                                    } else {
                                        onOpenFilePreview(node.path)
                                    }
                                },
                                onDownload = { onDownloadFile(node.path) }
                            )
                        }
                    }
                }

                if (uiState.isLoadingPreview) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Carregando arquivo do PC...",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRootDialog) {
        AlertDialog(
            onDismissRequest = { showRootDialog = false },
            title = { Text("Diretório no Computador") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Informe qualquer caminho de pasta no seu PC para navegar e baixar arquivos:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = customRootInput,
                        onValueChange = { customRootInput = it },
                        label = { Text("Caminho no PC") },
                        placeholder = { Text("/home/usuario ou C:\\Projetos") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        if (connected.worktree.isNotBlank()) {
                            OutlinedButton(onClick = { customRootInput = connected.worktree }) {
                                Text("Projeto Atual")
                            }
                        }
                        if (connected.home.isNotBlank()) {
                            OutlinedButton(onClick = { customRootInput = connected.home }) {
                                Text("Pasta Home")
                            }
                        }
                        OutlinedButton(onClick = { customRootInput = "/" }) {
                            Text("Raiz (/)")
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onChangeRootDirectory(customRootInput)
                    showRootDialog = false
                }) {
                    Text("Abrir Pasta")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onChangeRootDirectory(null)
                    showRootDialog = false
                }) {
                    Text("Padrão")
                }
            }
        )
    }
}

@Composable
private fun DirectoryBreadcrumbs(
    rootLabel: String,
    currentPath: String,
    onNavigate: (String) -> Unit,
    onNavigateUp: () -> Unit
) {
    val cleanSegments = remember(currentPath) {
        currentPath.replace('\\', '/')
            .trim('/')
            .split('/')
            .filter { it.isNotBlank() }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (cleanSegments.isNotEmpty()) {
            IconButton(
                onClick = onNavigateUp,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("navigate_up_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Voltar para pasta anterior",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onNavigate("") }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = rootLabel,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            var accumulated = ""
            cleanSegments.forEachIndexed { idx, segment ->
                accumulated = if (accumulated.isEmpty()) segment else "$accumulated/$segment"
                val targetPath = accumulated
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = if (idx == cleanSegments.lastIndex)
                        MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onNavigate(targetPath) }
                ) {
                    Text(
                        text = segment,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteFileRow(
    node: RemoteFileNode,
    isDownloading: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit
) {
    val (icon, tint) = remember(node.name, node.isDirectory) {
        iconForFile(node.name, node.isDirectory)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("file_row_${node.name}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = tint.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (node.statusLabel != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = node.statusLabel.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = when {
                            node.isDirectory -> "Pasta"
                            node.size != null -> formatBytes(node.size)
                            else -> node.path
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!node.isDirectory) {
                if (isDownloading) {
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    }
                } else {
                    IconButton(
                        onClick = onDownload,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("download_file_${node.name}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Baixar ${node.name}",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

private fun iconForFile(name: String, isDir: Boolean): Pair<ImageVector, Color> {
    if (isDir) return Icons.Default.Folder to Color(0xFF38BDF8)
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "kt", "kts", "java", "ts", "tsx", "js", "jsx", "py", "rs", "go", "c", "cpp", "sh" ->
            Icons.Default.Code to Color(0xFF10E89A)
        "json", "yaml", "yml", "toml", "xml" ->
            Icons.Default.DataObject to Color(0xFFFBBF24)
        "md", "txt", "log", "csv" ->
            Icons.Default.Description to Color(0xFF94A3B8)
        "png", "jpg", "jpeg", "webp", "svg", "gif" ->
            Icons.Default.Image to Color(0xFFC084FC)
        "zip", "tar", "gz", "7z", "apk", "aab" ->
            Icons.Default.Archive to Color(0xFFFB923C)
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to Color(0xFFCBD5E1)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.2f MB".format(mb)
}

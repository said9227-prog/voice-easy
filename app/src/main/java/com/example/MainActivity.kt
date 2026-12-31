package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.presentation.VoiceEasyViewModel
import com.example.presentation.editor.EditorScreen
import com.example.presentation.history.HistoryScreen
import com.example.presentation.home.RecordScreen
import com.example.presentation.models.ModelsScreen
import com.example.presentation.settings.SettingsScreen
import com.example.ui.components.stringsFor
import com.example.ui.theme.VoiceEasyTheme

private enum class AppTab(
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    RECORD(Icons.Filled.Mic, Icons.Outlined.Mic, "nav_record"),
    HISTORY(Icons.Filled.History, Icons.Outlined.History, "nav_history"),
    MODELS(Icons.Filled.CloudDownload, Icons.Outlined.CloudDownload, "nav_models"),
    SETTINGS(Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
}

class MainActivity : ComponentActivity() {

    private val viewModel: VoiceEasyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by viewModel.prefs.collectAsStateWithLifecycle()
            VoiceEasyTheme(
                themeMode = prefs.themeMode,
                appLanguage = prefs.appLanguage,
            ) {
                VoiceEasyRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun VoiceEasyRoot(viewModel: VoiceEasyViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val history by viewModel.historyItems.collectAsStateWithLifecycle()
    val waveformBars by viewModel.waveformBars.collectAsStateWithLifecycle()
    val elapsedMs by viewModel.elapsedMs.collectAsStateWithLifecycle()

    val strings = remember(prefs.appLanguage) { stringsFor(prefs.appLanguage) }
    var currentTab by remember { mutableStateOf(AppTab.RECORD) }
    var showMicRationale by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startRecording()
        } else {
            viewModel.notifyMessage(strings.micPermissionDenied)
        }
    }

    fun requestStartRecording() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.startRecording()
        } else {
            showMicRationale = true
        }
    }

    fun copyText(text: String) {
        if (text.isBlank()) return
        val cb = context.getSystemService(ClipboardManager::class.java)
        cb?.setPrimaryClip(ClipData.newPlainText("Voice Easy", text))
        viewModel.notifyMessage(strings.copiedToast)
    }

    fun shareText(text: String) {
        if (text.isBlank()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, strings.share))
    }

    if (showMicRationale) {
        AlertDialog(
            onDismissRequest = { showMicRationale = false },
            title = { Text(strings.micRationaleTitle) },
            text = { Text(strings.micRationaleBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMicRationale = false
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.testTag("grant_mic_permission_button"),
                ) {
                    Text(strings.grantPermission)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMicRationale = false }) {
                    Text(strings.dismiss)
                }
            },
        )
    }

    val editing = uiState.editingItem
    if (editing != null) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
            EditorScreen(
                item = editing,
                strings = strings,
                onBack = viewModel::closeItemEditor,
                onSave = viewModel::saveEditedItem,
                onCopy = ::copyText,
                onShare = ::shareText,
                onDelete = viewModel::deleteItem,
                modifier = Modifier.padding(innerPadding),
            )
        }
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            val label = when (tab) {
                                AppTab.RECORD -> strings.navRecord
                                AppTab.HISTORY -> strings.navHistory
                                AppTab.MODELS -> strings.navModels
                                AppTab.SETTINGS -> strings.navSettings
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    if (tab == AppTab.MODELS) viewModel.refreshStorageAndModels()
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            val label = when (tab) {
                                AppTab.RECORD -> strings.navRecord
                                AppTab.HISTORY -> strings.navHistory
                                AppTab.MODELS -> strings.navModels
                                AppTab.SETTINGS -> strings.navSettings
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    if (tab == AppTab.MODELS) viewModel.refreshStorageAndModels()
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }

                when (currentTab) {
                    AppTab.RECORD -> RecordScreen(
                        uiState = uiState,
                        strings = strings,
                        appLanguage = prefs.appLanguage,
                        selectedLangCode = prefs.recognitionLanguage,
                        isModelReady = viewModel.isModelReadyForCurrentLanguage(),
                        waveformBars = waveformBars,
                        elapsedMs = elapsedMs,
                        recentHistory = history,
                        onSelectLanguage = viewModel::setRecognitionLanguage,
                        onStartRecording = ::requestStartRecording,
                        onPauseRecording = viewModel::pauseRecording,
                        onResumeRecording = viewModel::resumeRecording,
                        onStopRecording = viewModel::stopRecording,
                        onCancelRecording = viewModel::cancelRecording,
                        onTextChange = viewModel::updateCommittedText,
                        onUndo = viewModel::undoTextEdit,
                        onCopy = ::copyText,
                        onShare = ::shareText,
                        onSave = { viewModel.saveCurrentTranscript() },
                        onClear = viewModel::clearTranscript,
                        onDismissError = viewModel::dismissError,
                        onNavigateToModels = {
                            currentTab = AppTab.MODELS
                            viewModel.refreshStorageAndModels()
                        },
                        onNavigateToHistory = { currentTab = AppTab.HISTORY },
                        onNavigateToSettings = { currentTab = AppTab.SETTINGS },
                        onOpenHistoryItem = viewModel::openItemForEditing,
                    )

                    AppTab.HISTORY -> HistoryScreen(
                        items = history,
                        searchQuery = uiState.searchQuery,
                        sortOrder = uiState.sortOrder,
                        strings = strings,
                        onSearchChange = viewModel::setSearchQuery,
                        onSortChange = viewModel::setSortOrder,
                        onOpenItem = viewModel::openItemForEditing,
                        onCopy = ::copyText,
                        onShare = ::shareText,
                        onRename = viewModel::renameItem,
                        onDelete = viewModel::deleteItem,
                    )

                    AppTab.MODELS -> ModelsScreen(
                        modelStatuses = models,
                        availableStorageBytes = uiState.availableStorageBytes,
                        appLanguage = prefs.appLanguage,
                        strings = strings,
                        onDownload = viewModel::downloadModel,
                        onPause = viewModel::pauseModelDownload,
                        onCancel = viewModel::cancelModelDownload,
                        onDelete = viewModel::deleteModel,
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        prefs = prefs,
                        strings = strings,
                        onSetAppLanguage = viewModel::setAppLanguage,
                        onSetRecognitionLanguage = viewModel::setRecognitionLanguage,
                        onSetThemeMode = viewModel::setThemeMode,
                        onSetPerformanceMode = viewModel::setPerformanceMode,
                        onSetSaveAudio = viewModel::setSaveOriginalAudio,
                        onSetAutoSave = viewModel::setAutoSaveTranscriptions,
                        onClearAllData = viewModel::clearAllAppData,
                    )
                }
            }
        }
    }
}

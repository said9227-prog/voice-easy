package com.example.presentation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.VoiceEasyApp
import com.example.core.model.ModelCatalog
import com.example.core.nativeengine.EngineAvailability
import com.example.core.nativeengine.TinyAsrEventParser
import com.example.data.preferences.UserPrefs
import com.example.domain.model.AppLanguage
import com.example.domain.model.ModelStatus
import com.example.domain.model.PerformanceMode
import com.example.domain.model.RecordingStatus
import com.example.domain.model.SortOrder
import com.example.domain.model.ThemeMode
import com.example.domain.model.TinyAsrModelSpec
import com.example.domain.model.TranscriptionItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MainUiState(
    val recordingStatus: RecordingStatus = RecordingStatus.READY,
    val committedText: String = "",
    val partialText: String = "",
    val errorMessage: String? = null,
    val engineAvailability: EngineAvailability = EngineAvailability.Unavailable("Initializing..."),
    val searchQuery: String = "",
    val sortOrder: SortOrder = SortOrder.NEWEST,
    val editingItem: TranscriptionItem? = null,
    val editorUndoStack: List<String> = emptyList(),
    val availableStorageBytes: Long = 0L,
    val lastAudioFilePath: String? = null,
    val lastDurationMs: Long = 0L,
    val detectedLanguageHint: String? = null,
)

class VoiceEasyViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as VoiceEasyApp).container
    private val repository = container.transcriptionRepository
    private val prefsRepo = container.preferencesRepository
    private val modelManager = container.modelManager
    private val audioRecorder = container.audioRecorder
    private val engine = container.tinyAsrEngine

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val prefs: StateFlow<UserPrefs> = prefsRepo.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserPrefs(),
    )

    val models: StateFlow<Map<String, ModelStatus>> = modelManager.models

    val waveformBars: StateFlow<List<Float>> = audioRecorder.waveformBars
    val elapsedMs: StateFlow<Long> = audioRecorder.elapsedMs

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents = _toastEvents.asSharedFlow()

    private val sortOrderFlow = MutableStateFlow(SortOrder.NEWEST)
    private val searchQueryFlow = MutableStateFlow("")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val historyItems: StateFlow<List<TranscriptionItem>> = sortOrderFlow
        .flatMapLatest { order -> repository.observeAll(order) }
        .combine(searchQueryFlow) { items, query ->
            val q = query.trim()
            if (q.isEmpty()) items
            else items.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.text.contains(q, ignoreCase = true) ||
                    it.languageCode.contains(q, ignoreCase = true)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    private var consumerJob: Job? = null
    private var activeRecordingFile: File? = null

    init {
        val availability = engine.initialize()
        _uiState.update {
            it.copy(
                engineAvailability = availability,
                availableStorageBytes = modelManager.getAvailableStorageBytes(),
            )
        }
    }

    fun refreshStorageAndModels() {
        modelManager.refreshStatuses()
        _uiState.update {
            it.copy(availableStorageBytes = modelManager.getAvailableStorageBytes())
        }
    }

    fun startRecording() {
        val currentPrefs = prefs.value
        val availability = _uiState.value.engineAvailability
        if (availability is EngineAvailability.Unavailable) {
            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.ERROR,
                    errorMessage = availability.reason,
                )
            }
            return
        }

        val langSpec = ModelCatalog.findModelForLanguage(currentPrefs.recognitionLanguage)
        val vadSpec = ModelCatalog.sileroVad
        if (langSpec == null || !modelManager.isInstalled(langSpec) || !modelManager.isInstalled(vadSpec)) {
            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.ERROR,
                    errorMessage = "Required model (${langSpec?.fileName ?: currentPrefs.recognitionLanguage} + silero_vad.onnx) is not downloaded yet.",
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.PROCESSING,
                    partialText = "",
                    errorMessage = null,
                )
            }

            val paraFile = modelManager.getUnpackedFile(ModelCatalog.tinyPar).takeIf { it.exists() }
            val loadRes = engine.loadModel(
                asrModelFile = modelManager.getUnpackedFile(langSpec),
                vadModelFile = modelManager.getUnpackedFile(vadSpec),
                paraModelFile = paraFile,
                performanceMode = currentPrefs.performanceMode,
            )
            if (loadRes.isFailure) {
                _uiState.update {
                    it.copy(
                        recordingStatus = RecordingStatus.ERROR,
                        errorMessage = loadRes.exceptionOrNull()?.message ?: "Failed to load TinyASR model.",
                    )
                }
                return@launch
            }

            val sessionRes = engine.startSession(
                langCode = currentPrefs.recognitionLanguage,
                performanceMode = currentPrefs.performanceMode,
            )
            if (sessionRes.isFailure) {
                _uiState.update {
                    it.copy(
                        recordingStatus = RecordingStatus.ERROR,
                        errorMessage = sessionRes.exceptionOrNull()?.message ?: "Failed to start recognition session.",
                    )
                }
                return@launch
            }

            activeRecordingFile = audioRecorder.start(
                scope = viewModelScope,
                saveWavFile = currentPrefs.saveOriginalAudio,
                onFocusLost = { pauseRecording() },
                onError = { msg ->
                    viewModelScope.launch {
                        _uiState.update {
                            it.copy(
                                recordingStatus = RecordingStatus.ERROR,
                                errorMessage = msg,
                            )
                        }
                    }
                },
            )

            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.RECORDING,
                    lastAudioFilePath = activeRecordingFile?.absolutePath,
                )
            }

            consumerJob?.cancel()
            consumerJob = viewModelScope.launch {
                for (pcmChunk in audioRecorder.audioFrames) {
                    val result = engine.acceptAudio(pcmChunk)
                    result.onSuccess { events ->
                        applyEngineEvents(events)
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                recordingStatus = RecordingStatus.ERROR,
                                errorMessage = err.message ?: "TinyASR inference error.",
                            )
                        }
                    }
                }
            }
        }
    }

    fun pauseRecording() {
        if (_uiState.value.recordingStatus == RecordingStatus.RECORDING) {
            audioRecorder.pause()
            _uiState.update { it.copy(recordingStatus = RecordingStatus.PAUSED) }
        }
    }

    fun resumeRecording() {
        if (_uiState.value.recordingStatus == RecordingStatus.PAUSED) {
            audioRecorder.resume()
            _uiState.update { it.copy(recordingStatus = RecordingStatus.RECORDING) }
        }
    }

    fun stopRecording() {
        val status = _uiState.value.recordingStatus
        if (status != RecordingStatus.RECORDING && status != RecordingStatus.PAUSED) return

        val finalDuration = audioRecorder.elapsedMs.value
        val savedWav = audioRecorder.stop()
        activeRecordingFile = savedWav

        viewModelScope.launch {
            _uiState.update { it.copy(recordingStatus = RecordingStatus.PROCESSING) }
            consumerJob?.join()
            consumerJob = null

            val finalEvents = engine.getFinalResult()
            finalEvents.onSuccess { events ->
                applyEngineEvents(events)
            }
            engine.stopSession()

            val currentText = _uiState.value.committedText.trim()
            val mergedText = if (currentText.isEmpty() && _uiState.value.partialText.isNotBlank()) {
                _uiState.value.partialText.trim()
            } else {
                currentText
            }

            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.COMPLETED,
                    committedText = mergedText,
                    partialText = "",
                    lastDurationMs = finalDuration,
                    lastAudioFilePath = savedWav?.absolutePath,
                )
            }

            if (prefs.value.autoSaveTranscriptions && mergedText.isNotBlank()) {
                saveCurrentTranscript(silent = true)
            }
        }
    }

    fun cancelRecording() {
        consumerJob?.cancel()
        consumerJob = null
        audioRecorder.cancel()
        activeRecordingFile = null
        viewModelScope.launch {
            engine.stopSession()
            _uiState.update {
                it.copy(
                    recordingStatus = RecordingStatus.READY,
                    partialText = "",
                    errorMessage = null,
                    lastAudioFilePath = null,
                )
            }
        }
    }

    private fun applyEngineEvents(events: List<com.example.domain.model.TinyAsrEvent>) {
        if (events.isEmpty()) return
        _uiState.update { state ->
            var committed = state.committedText
            var partial = state.partialText
            for (ev in events) {
                if (ev.replacedText != null) {
                    committed = ev.replacedText
                    partial = ""
                } else {
                    for (wordChunk in ev.committedWords) {
                        committed = TinyAsrEventParser.appendCommittedChunk(committed, wordChunk)
                    }
                    if (ev.committedWords.isNotEmpty() && ev.partialText.isEmpty()) {
                        partial = ""
                    }
                }
                if (ev.partialText.isNotEmpty()) {
                    partial = ev.partialText
                }
            }
            state.copy(committedText = committed, partialText = partial)
        }
    }

    fun updateCommittedText(newText: String) {
        _uiState.update { state ->
            val undo = if (newText != state.committedText) {
                (state.editorUndoStack + state.committedText).takeLast(20)
            } else {
                state.editorUndoStack
            }
            state.copy(committedText = newText, editorUndoStack = undo)
        }
    }

    fun undoTextEdit() {
        _uiState.update { state ->
            val prev = state.editorUndoStack.lastOrNull() ?: return@update state
            state.copy(
                committedText = prev,
                editorUndoStack = state.editorUndoStack.dropLast(1),
            )
        }
    }

    fun clearTranscript() {
        _uiState.update {
            it.copy(
                committedText = "",
                partialText = "",
                recordingStatus = RecordingStatus.READY,
                lastAudioFilePath = null,
                lastDurationMs = 0L,
                editorUndoStack = emptyList(),
                errorMessage = null,
            )
        }
    }

    fun saveCurrentTranscript(titleOverride: String? = null, silent: Boolean = false) {
        val text = _uiState.value.committedText.trim()
        if (text.isEmpty()) return
        val currentPrefs = prefs.value
        val modelSpec = ModelCatalog.findModelForLanguage(currentPrefs.recognitionLanguage)
        val defaultTitle = titleOverride?.trim().takeUnless { it.isNullOrEmpty() }
            ?: generateTitle(text, currentPrefs.appLanguage)

        viewModelScope.launch {
            repository.save(
                TranscriptionItem(
                    title = defaultTitle,
                    text = text,
                    languageCode = currentPrefs.recognitionLanguage,
                    modelId = modelSpec?.id ?: currentPrefs.recognitionLanguage,
                    durationMs = _uiState.value.lastDurationMs,
                    audioFilePath = _uiState.value.lastAudioFilePath,
                ),
            )
            if (!silent) {
                _toastEvents.tryEmit(
                    if (currentPrefs.appLanguage == AppLanguage.ARABIC) {
                        "تم حفظ التفريغ في السجل"
                    } else {
                        "Saved to history"
                    },
                )
            }
        }
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setSortOrder(order: SortOrder) {
        sortOrderFlow.value = order
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun openItemForEditing(item: TranscriptionItem) {
        _uiState.update { it.copy(editingItem = item) }
    }

    fun closeItemEditor() {
        _uiState.update { it.copy(editingItem = null) }
    }

    fun saveEditedItem(item: TranscriptionItem) {
        viewModelScope.launch {
            repository.update(item)
            _uiState.update { it.copy(editingItem = item) }
            _toastEvents.tryEmit(
                if (prefs.value.appLanguage == AppLanguage.ARABIC) "تم حفظ التعديلات" else "Changes saved",
            )
        }
    }

    fun renameItem(item: TranscriptionItem, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.update(item.copy(title = clean))
        }
    }

    fun deleteItem(item: TranscriptionItem) {
        viewModelScope.launch {
            repository.delete(item, deleteAudioFile = true)
            if (_uiState.value.editingItem?.id == item.id) {
                _uiState.update { it.copy(editingItem = null) }
            }
        }
    }

    // --- Model Manager actions ---

    fun downloadModel(spec: TinyAsrModelSpec) {
        val job = viewModelScope.launch {
            modelManager.downloadModel(spec)
            _uiState.update {
                it.copy(availableStorageBytes = modelManager.getAvailableStorageBytes())
            }
        }
        modelManager.registerJob(spec.id, job)
    }

    fun pauseModelDownload(spec: TinyAsrModelSpec) {
        modelManager.pauseDownload(spec)
    }

    fun cancelModelDownload(spec: TinyAsrModelSpec) {
        modelManager.cancelDownload(spec)
        _uiState.update {
            it.copy(availableStorageBytes = modelManager.getAvailableStorageBytes())
        }
    }

    fun deleteModel(spec: TinyAsrModelSpec) {
        modelManager.deleteModel(spec)
        _uiState.update {
            it.copy(availableStorageBytes = modelManager.getAvailableStorageBytes())
        }
    }

    // --- Settings actions ---

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch { prefsRepo.setAppLanguage(language) }
    }

    fun setRecognitionLanguage(langCode: String) {
        viewModelScope.launch { prefsRepo.setRecognitionLanguage(langCode) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setPerformanceMode(mode: PerformanceMode) {
        viewModelScope.launch { prefsRepo.setPerformanceMode(mode) }
    }

    fun setSaveOriginalAudio(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setSaveOriginalAudio(enabled) }
    }

    fun setAutoSaveTranscriptions(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoSaveTranscriptions(enabled) }
    }

    fun clearAllAppData() {
        viewModelScope.launch {
            cancelRecording()
            engine.release()
            repository.deleteAll()
            prefsRepo.clearAll()
            modelManager.deleteAllModels()
            _uiState.update {
                it.copy(
                    committedText = "",
                    partialText = "",
                    recordingStatus = RecordingStatus.READY,
                    editingItem = null,
                    availableStorageBytes = modelManager.getAvailableStorageBytes(),
                )
            }
            _toastEvents.tryEmit(
                if (prefs.value.appLanguage == AppLanguage.ARABIC) {
                    "تم مسح جميع بيانات التطبيق"
                } else {
                    "All app data cleared"
                },
            )
        }
    }

    fun dismissError() {
        _uiState.update {
            it.copy(
                errorMessage = null,
                recordingStatus = if (it.recordingStatus == RecordingStatus.ERROR) {
                    RecordingStatus.READY
                } else it.recordingStatus,
            )
        }
    }

    fun isModelReadyForCurrentLanguage(): Boolean =
        modelManager.isReadyForLanguage(prefs.value.recognitionLanguage)

    fun notifyMessage(message: String) {
        _toastEvents.tryEmit(message)
    }

    private fun generateTitle(text: String, appLanguage: AppLanguage): String {
        val snippet = text.replace("\n", " ").trim().take(36)
        if (snippet.isNotEmpty()) return snippet
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val prefix = if (appLanguage == AppLanguage.ARABIC) "تسجيل" else "Recording"
        return "$prefix ${df.format(Date())}"
    }

    override fun onCleared() {
        super.onCleared()
        audioRecorder.stop()
        engine.shutdown()
    }
}

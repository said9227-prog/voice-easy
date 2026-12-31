package com.example

import android.app.Application
import com.example.core.audio.AudioRecorderManager
import com.example.core.model.ModelManager
import com.example.core.nativeengine.NativeTinyAsrEngine
import com.example.data.local.VoiceEasyDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.TranscriptionRepository

class VoiceEasyContainer(application: Application) {
    val database: VoiceEasyDatabase by lazy { VoiceEasyDatabase.getInstance(application) }
    val transcriptionRepository: TranscriptionRepository by lazy {
        TranscriptionRepository(database.transcriptionDao())
    }
    val preferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(application)
    }
    val modelManager: ModelManager by lazy { ModelManager(application) }
    val audioRecorder: AudioRecorderManager by lazy { AudioRecorderManager(application) }
    val tinyAsrEngine: NativeTinyAsrEngine by lazy { NativeTinyAsrEngine() }
}

class VoiceEasyApp : Application() {
    lateinit var container: VoiceEasyContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = VoiceEasyContainer(this)
    }
}

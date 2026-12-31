package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TranscriptionEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class VoiceEasyDatabase : RoomDatabase() {
    abstract fun transcriptionDao(): TranscriptionDao

    companion object {
        @Volatile
        private var instance: VoiceEasyDatabase? = null

        fun getInstance(context: Context): VoiceEasyDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoiceEasyDatabase::class.java,
                    "voice_easy.db",
                ).build().also { instance = it }
            }
    }
}

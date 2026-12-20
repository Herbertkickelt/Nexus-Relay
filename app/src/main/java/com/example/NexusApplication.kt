package com.example

import android.app.Application
import com.example.data.local.NexusDatabase
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.remote.OpenAiApiClient
import com.example.data.repository.NexusRepository
import com.example.security.AndroidKeystoreCipher

class NexusApplication : Application() {

    val database: NexusDatabase by lazy { NexusDatabase.getInstance(this) }
    val preferencesRepository: AppPreferencesRepository by lazy { AppPreferencesRepository(this) }
    val repository: NexusRepository by lazy {
        NexusRepository(
            providerDao = database.providerDao(),
            chatDao = database.chatDao(),
            webProfileDao = database.webProfileDao(),
            userScriptDao = database.userScriptDao(),
            catalogCacheDao = database.catalogCacheDao(),
            probeLogDao = database.probeLogDao(),
            preferences = preferencesRepository,
            secretCipher = AndroidKeystoreCipher(),
            apiClient = OpenAiApiClient()
        )
    }
}

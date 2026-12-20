package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_relay_prefs")

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val ACTIVE_PROVIDER_ID = longPreferencesKey("active_provider_id")
        val ACTIVE_WEB_PROFILE_ID = longPreferencesKey("active_web_profile_id")
        val DEFAULTS_SEEDED = booleanPreferencesKey("defaults_seeded")
        val CATALOG_SEED_VERSION = longPreferencesKey("catalog_seed_version")
        val BIOMETRIC_VAULT_LOCK = booleanPreferencesKey("biometric_vault_lock")
        val FLAG_SECURE_ENABLED = booleanPreferencesKey("flag_secure_enabled")
        val THIRD_PARTY_COOKIES_ALLOWED = booleanPreferencesKey("third_party_cookies_allowed")
        val CACHED_LIVE_CATALOG_JSON = stringPreferencesKey("cached_live_catalog_json")
        val CHAT_TARGET_MODE = stringPreferencesKey("chat_target_mode")
    }

    val themePreference: Flow<ThemePreference> = context.dataStore.data.map { prefs ->
        when (prefs[Keys.THEME_MODE]) {
            ThemePreference.LIGHT.name -> ThemePreference.LIGHT
            ThemePreference.DARK.name -> ThemePreference.DARK
            else -> ThemePreference.SYSTEM
        }
    }

    val dynamicColorEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DYNAMIC_COLOR] ?: true
    }

    val activeProviderId: Flow<Long?> = context.dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_PROVIDER_ID]
    }

    val activeWebProfileId: Flow<Long?> = context.dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_WEB_PROFILE_ID]
    }

    val defaultsSeeded: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DEFAULTS_SEEDED] ?: false
    }

    val catalogSeedVersion: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[Keys.CATALOG_SEED_VERSION] ?: 0L
    }

    val biometricVaultLock: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.BIOMETRIC_VAULT_LOCK] ?: false
    }

    val flagSecureEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.FLAG_SECURE_ENABLED] ?: false
    }

    val thirdPartyCookiesAllowed: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.THIRD_PARTY_COOKIES_ALLOWED] ?: false
    }

    val cachedLiveCatalogJson: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.CACHED_LIVE_CATALOG_JSON] ?: ""
    }

    val chatTargetMode: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.CHAT_TARGET_MODE] ?: MODE_API
    }

    suspend fun setThemePreference(preference: ThemePreference) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = preference.name
        }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DYNAMIC_COLOR] = enabled
        }
    }

    suspend fun setActiveProviderId(id: Long?) {
        context.dataStore.edit { prefs ->
            if (id == null) prefs.remove(Keys.ACTIVE_PROVIDER_ID)
            else prefs[Keys.ACTIVE_PROVIDER_ID] = id
        }
    }

    suspend fun setActiveWebProfileId(id: Long?) {
        context.dataStore.edit { prefs ->
            if (id == null) prefs.remove(Keys.ACTIVE_WEB_PROFILE_ID)
            else prefs[Keys.ACTIVE_WEB_PROFILE_ID] = id
        }
    }

    suspend fun markDefaultsSeeded() {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEFAULTS_SEEDED] = true
        }
    }

    suspend fun setCatalogSeedVersion(version: Long) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CATALOG_SEED_VERSION] = version
        }
    }

    suspend fun setBiometricVaultLock(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_VAULT_LOCK] = enabled
        }
    }

    suspend fun setFlagSecureEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.FLAG_SECURE_ENABLED] = enabled
        }
    }

    suspend fun setThirdPartyCookiesAllowed(allowed: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THIRD_PARTY_COOKIES_ALLOWED] = allowed
        }
    }

    suspend fun setCachedLiveCatalogJson(json: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CACHED_LIVE_CATALOG_JSON] = json
        }
    }

    suspend fun setChatTargetMode(mode: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CHAT_TARGET_MODE] = mode
        }
    }

    companion object {
        const val MODE_API = "API"
        const val MODE_WEB_HEADLESS = "WEB_HEADLESS"
    }
}

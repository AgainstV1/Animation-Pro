package com.animationpro.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private val Context.animationProDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "animation_pro_secure_prefs",
)

/**
 * Minimal string key-value storage adapter backing [SecureKeyVault] and [McpSettingsRepository].
 * Enables deterministic JVM unit tests without mocking Android [Context].
 */
interface KeyValueStore {
    val allEntries: Flow<Map<String, String>>
    suspend fun getString(key: String): String?
    suspend fun putString(key: String, value: String)
    suspend fun remove(key: String)
    suspend fun removeAllWithPrefix(prefix: String)
}

/**
 * Production [KeyValueStore] backed by Jetpack DataStore Preferences.
 */
class DataStoreKeyValueStore(
    private val dataStore: DataStore<Preferences>,
) : KeyValueStore {

    constructor(context: Context) : this(context.applicationContext.animationProDataStore)

    override val allEntries: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        buildMap {
            for ((key, value) in prefs.asMap()) {
                if (value is String) {
                    put(key.name, value)
                }
            }
        }
    }

    override suspend fun getString(key: String): String? =
        dataStore.data.first()[stringPreferencesKey(key)]

    override suspend fun putString(key: String, value: String) {
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey(key)] = value
        }
    }

    override suspend fun remove(key: String) {
        dataStore.edit { prefs ->
            prefs.remove(stringPreferencesKey(key))
        }
    }

    override suspend fun removeAllWithPrefix(prefix: String) {
        dataStore.edit { prefs ->
            val keysToRemove = prefs.asMap().keys.filter { it.name.startsWith(prefix) }
            for (k in keysToRemove) {
                prefs.remove(k)
            }
        }
    }
}

/**
 * Lightweight in-memory [KeyValueStore] for JVM unit tests and previews.
 */
class InMemoryKeyValueStore(
    initial: Map<String, String> = emptyMap(),
) : KeyValueStore {
    private val state = MutableStateFlow(initial)

    override val allEntries: Flow<Map<String, String>> = state

    override suspend fun getString(key: String): String? = state.value[key]

    override suspend fun putString(key: String, value: String) {
        state.update { it + (key to value) }
    }

    override suspend fun remove(key: String) {
        state.update { it - key }
    }

    override suspend fun removeAllWithPrefix(prefix: String) {
        state.update { map -> map.filterKeys { !it.startsWith(prefix) } }
    }
}

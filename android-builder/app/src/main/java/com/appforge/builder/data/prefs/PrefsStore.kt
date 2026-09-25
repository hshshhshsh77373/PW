package com.appforge.builder.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.appforge.builder.DefaultPat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "appforge_prefs")

class PrefsStore(private val context: Context) {

    companion object {
        val KEY_PAT = stringPreferencesKey("github_pat")
        val KEY_DEFAULT_REPO = stringPreferencesKey("default_repo")
        val KEY_DEFAULT_BRANCH_PREFIX = stringPreferencesKey("default_branch_prefix")
        val KEY_THEME = stringPreferencesKey("theme")
        val KEY_USER_LOGIN = stringPreferencesKey("user_login")
        val KEY_NOTIFY_ON_COMPLETE = booleanPreferencesKey("notify_on_complete")
    }

    /**
     * Emits the stored PAT, or the XOR-decoded default if none has been saved yet.
     * Mirrors the web app's DEFAULT_PAT fallback — the app works out-of-the-box
     * without the user needing to enter anything on first launch.
     */
    val pat: Flow<String?> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_PAT]?.takeIf { it.isNotBlank() } ?: DefaultPat.value
        }

    val defaultRepo: Flow<String> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { storedRepo ->
            when (val repo = storedRepo[KEY_DEFAULT_REPO]) {
                null, "neet-ctrl/PW" -> "shakti-shakti/PW"
                else -> repo
            }
        }

    val defaultBranchPrefix: Flow<String> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { it[KEY_DEFAULT_BRANCH_PREFIX] ?: "build" }

    val theme: Flow<String> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { it[KEY_THEME] ?: "DARK" }

    val userLogin: Flow<String?> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { it[KEY_USER_LOGIN] }

    val notifyOnComplete: Flow<Boolean> = context.dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { it[KEY_NOTIFY_ON_COMPLETE] ?: true }

    suspend fun setPat(pat: String) = context.dataStore.edit { it[KEY_PAT] = pat }
    suspend fun clearPat() = context.dataStore.edit {
        it.remove(KEY_PAT)
        it.remove(KEY_USER_LOGIN)
    }
    suspend fun setDefaultRepo(repo: String) = context.dataStore.edit { it[KEY_DEFAULT_REPO] = repo }
    suspend fun setDefaultBranchPrefix(prefix: String) = context.dataStore.edit { it[KEY_DEFAULT_BRANCH_PREFIX] = prefix }
    suspend fun setTheme(theme: String) = context.dataStore.edit { it[KEY_THEME] = theme }
    suspend fun setUserLogin(login: String) = context.dataStore.edit { it[KEY_USER_LOGIN] = login }
    suspend fun setNotifyOnComplete(enabled: Boolean) = context.dataStore.edit { it[KEY_NOTIFY_ON_COMPLETE] = enabled }
}

package io.github.flypatang.khata.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

data class Settings(
    val currencySymbol: String = "₹",
    val fractionDigits: Int = 2,
    val appLock: Boolean = false,
    val backupEnabled: Boolean = false,
    val backupIntervalHours: Int = 24,        // 24 or 168
    val backupKeep: Int = 14,
    val folderUri: String = "",               // SAF tree URI; "" = folder target off
    val webDavUrl: String = "",               // "" = WebDAV target off
    val webDavUser: String = "",
    val allowInsecureLan: Boolean = false,
    val lastBackupAt: Long = 0,
    val lastBackupMessage: String = "",
    val lastBackupOk: Boolean = true,
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsStore(context: Context) {
    private val store: DataStore<Preferences> = context.applicationContext.settingsDataStore

    val settings: Flow<Settings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toSettings() }

    /** Reads the current settings inside a single edit, applies [transform] and writes every key. */
    suspend fun update(transform: (Settings) -> Settings) {
        store.edit { prefs ->
            prefs.writeAll(transform(prefs.toSettings()))
        }
    }

    private companion object {
        val CURRENCY_SYMBOL = stringPreferencesKey("currency_symbol")
        val FRACTION_DIGITS = intPreferencesKey("fraction_digits")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val BACKUP_ENABLED = booleanPreferencesKey("backup_enabled")
        val BACKUP_INTERVAL_HOURS = intPreferencesKey("backup_interval_hours")
        val BACKUP_KEEP = intPreferencesKey("backup_keep")
        val FOLDER_URI = stringPreferencesKey("folder_uri")
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val ALLOW_INSECURE_LAN = booleanPreferencesKey("allow_insecure_lan")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val LAST_BACKUP_MESSAGE = stringPreferencesKey("last_backup_message")
        val LAST_BACKUP_OK = booleanPreferencesKey("last_backup_ok")

        fun Preferences.toSettings(): Settings {
            val d = Settings()
            return Settings(
                currencySymbol = this[CURRENCY_SYMBOL] ?: d.currencySymbol,
                fractionDigits = this[FRACTION_DIGITS] ?: d.fractionDigits,
                appLock = this[APP_LOCK] ?: d.appLock,
                backupEnabled = this[BACKUP_ENABLED] ?: d.backupEnabled,
                backupIntervalHours = this[BACKUP_INTERVAL_HOURS] ?: d.backupIntervalHours,
                backupKeep = this[BACKUP_KEEP] ?: d.backupKeep,
                folderUri = this[FOLDER_URI] ?: d.folderUri,
                webDavUrl = this[WEBDAV_URL] ?: d.webDavUrl,
                webDavUser = this[WEBDAV_USER] ?: d.webDavUser,
                allowInsecureLan = this[ALLOW_INSECURE_LAN] ?: d.allowInsecureLan,
                lastBackupAt = this[LAST_BACKUP_AT] ?: d.lastBackupAt,
                lastBackupMessage = this[LAST_BACKUP_MESSAGE] ?: d.lastBackupMessage,
                lastBackupOk = this[LAST_BACKUP_OK] ?: d.lastBackupOk,
            )
        }

        fun MutablePreferences.writeAll(s: Settings) {
            this[CURRENCY_SYMBOL] = s.currencySymbol
            this[FRACTION_DIGITS] = s.fractionDigits
            this[APP_LOCK] = s.appLock
            this[BACKUP_ENABLED] = s.backupEnabled
            this[BACKUP_INTERVAL_HOURS] = s.backupIntervalHours
            this[BACKUP_KEEP] = s.backupKeep
            this[FOLDER_URI] = s.folderUri
            this[WEBDAV_URL] = s.webDavUrl
            this[WEBDAV_USER] = s.webDavUser
            this[ALLOW_INSECURE_LAN] = s.allowInsecureLan
            this[LAST_BACKUP_AT] = s.lastBackupAt
            this[LAST_BACKUP_MESSAGE] = s.lastBackupMessage
            this[LAST_BACKUP_OK] = s.lastBackupOk
        }
    }
}

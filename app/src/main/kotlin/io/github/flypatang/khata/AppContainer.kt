package io.github.flypatang.khata

import android.content.Context
import io.github.flypatang.khata.backup.BackupManager
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.SecretStore
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.data.db.KhataDatabase

/** Manual dependency injection. Every piece is created on first use. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: KhataDatabase by lazy { KhataDatabase.build(appContext) }
    val repository: Repository by lazy { Repository(database) }
    val settingsStore: SettingsStore by lazy { SettingsStore(appContext) }
    val secretStore: SecretStore by lazy { SecretStore(appContext) }
    val backupManager: BackupManager by lazy {
        BackupManager(appContext, repository, settingsStore, secretStore)
    }

    /**
     * App lock state, owned here so it survives activity recreation (rotation) and dies with the
     * process. Times come from SystemClock.elapsedRealtime(). 0 means "never" / "not set".
     */
    @Volatile var lastUnlockedAtMillis: Long = 0L
    @Volatile var backgroundedAtMillis: Long = 0L
}

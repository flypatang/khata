package io.github.flypatang.khata

import android.app.Application
import io.github.flypatang.khata.backup.BackupScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class KhataApp : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Startup work must never crash the app: each step is guarded on its own so that one
        // failure does not stop the others.
        startupScope.launch {
            try {
                container.repository.seedIfEmpty()
            } catch (e: Exception) {
                // Seeding is retried on the next start; nothing to show here.
            }
            try {
                container.repository.materialiseRecurring(LocalDate.now().toEpochDay())
            } catch (e: Exception) {
                // Due recurring transactions are created on the next start.
            }
            try {
                BackupScheduler.apply(this@KhataApp, container.settingsStore.settings.first())
            } catch (e: Exception) {
                // The schedule is re-applied on the next start and whenever settings change.
            }
        }
    }
}

package io.github.flypatang.khata

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.fragment.app.FragmentActivity
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.ui.AppNav
import io.github.flypatang.khata.ui.theme.KhataTheme

private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK or
    BiometricManager.Authenticators.DEVICE_CREDENTIAL
private const val RELOCK_AFTER_MS = 60_000L

class MainActivity : FragmentActivity() {

    private val container: AppContainer get() = (application as KhataApp).container
    private val settingsStore: SettingsStore get() = container.settingsStore

    /** Mirrors settings.appLock for onStop, which only records a background time when locking is on. */
    private var appLockOn = false

    /**
     * True while the process-level lock timestamps say the user must authenticate. The lock screen
     * is shown only when this is true AND the current settings have appLock on.
     */
    private var locked by mutableStateOf(true)

    private var promptShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // Rotation recreates this activity; the lock state lives in the container, so read it back.
        locked = container.lastUnlockedAtMillis == 0L

        setContent {
            KhataTheme {
                val settings: Settings? by settingsStore.settings.collectAsStateWithLifecycle(initialValue = null)
                LaunchedEffect(settings) {
                    val s = settings ?: return@LaunchedEffect
                    appLockOn = s.appLock
                    // With the lock off, mark the session as unlocked so turning the lock on later
                    // does not lock the user out straight away.
                    if (!s.appLock && container.lastUnlockedAtMillis == 0L) {
                        container.lastUnlockedAtMillis = SystemClock.elapsedRealtime()
                    }
                    locked = container.lastUnlockedAtMillis == 0L
                }
                Box(Modifier.fillMaxSize()) {
                    val current = settings
                    when {
                        current == null -> Surface(Modifier.fillMaxSize()) {}
                        // Either the lock screen or AppNav is composed, never both: nothing from the
                        // app is in the composition (or the accessibility tree) while locked.
                        current.appLock && locked -> LockScreen(onUnlock = { requestUnlock() })
                        else -> AppNav()
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // A rotation stops the activity too; that is not leaving the app.
        if (!isChangingConfigurations && appLockOn) {
            container.backgroundedAtMillis = SystemClock.elapsedRealtime()
        }
    }

    override fun onStart() {
        super.onStart()
        val c = container
        val backgroundedAt = c.backgroundedAtMillis
        // Consume the background time. Locking is kept in lastUnlockedAtMillis, so a later rotation
        // does not forget it.
        c.backgroundedAtMillis = 0L
        if (backgroundedAt != 0L && SystemClock.elapsedRealtime() - backgroundedAt > RELOCK_AFTER_MS) {
            c.lastUnlockedAtMillis = 0L
        }
        locked = c.lastUnlockedAtMillis == 0L
    }

    private fun markUnlocked() {
        container.lastUnlockedAtMillis = SystemClock.elapsedRealtime()
        container.backgroundedAtMillis = 0L
        locked = false
    }

    /** Shows the system unlock prompt, or unlocks when no credential can exist to check. */
    private fun requestUnlock() {
        if (!locked || promptShowing) return
        val manager = BiometricManager.from(this)
        when (manager.canAuthenticate(AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> showPrompt()
            // No credential can exist, so there is nothing to check: do not trap the user.
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> markUnlocked()
            // Hardware unavailable, a pending security update, lockout and unknown states never unlock
            // here. The prompt reports the problem, and the Unlock button retries.
            else -> showPrompt()
        }
    }

    private fun showPrompt() {
        promptShowing = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                promptShowing = false
                markUnlocked()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                promptShowing = false
            }
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
        // No negative button: one is not allowed when DEVICE_CREDENTIAL is accepted.
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Khata")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        prompt.authenticate(info)
    }

    @Composable
    private fun LockScreen(onUnlock: () -> Unit) {
        LaunchedEffect(Unit) { onUnlock() }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(16.dp))
                Text("Khata", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(24.dp))
                Button(onClick = onUnlock) { Text("Unlock") }
            }
        }
    }
}

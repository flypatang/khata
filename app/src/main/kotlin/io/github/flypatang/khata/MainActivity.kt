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
import androidx.compose.foundation.layout.width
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

    private val settingsStore: SettingsStore by lazy { (application as KhataApp).container.settingsStore }

    /** True until the app is unlocked. Starts true so a cold start with app lock on never shows content. */
    private var locked by mutableStateOf(true)

    /** Mirrors settings.appLock for the lifecycle callbacks. */
    private var appLockOn = false

    private var stoppedAtMs = 0L
    private var promptShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        setContent {
            KhataTheme {
                val settings: Settings? by settingsStore.settings.collectAsStateWithLifecycle(initialValue = null)
                LaunchedEffect(settings) {
                    val s = settings ?: return@LaunchedEffect
                    appLockOn = s.appLock
                    if (!s.appLock) locked = false
                }
                Box(Modifier.fillMaxSize()) {
                    when {
                        settings == null -> Surface(Modifier.fillMaxSize()) {}
                        else -> {
                            AppNav()
                            if (locked && settings?.appLock == true) {
                                LockScreen(onUnlock = { requestUnlock() })
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        stoppedAtMs = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        if (appLockOn && stoppedAtMs != 0L && SystemClock.elapsedRealtime() - stoppedAtMs > RELOCK_AFTER_MS) {
            locked = true
        }
    }

    /** Shows the system unlock prompt, or unlocks when the device has no credential to check. */
    private fun requestUnlock() {
        if (!locked || promptShowing) return
        val manager = BiometricManager.from(this)
        when (manager.canAuthenticate(AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> showPrompt()
            // Nothing is enrolled or the device cannot check anything: do not trap the user.
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> locked = false
            // Lockout and unknown states: the prompt itself reports the problem.
            else -> showPrompt()
        }
    }

    private fun showPrompt() {
        promptShowing = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                promptShowing = false
                locked = false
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

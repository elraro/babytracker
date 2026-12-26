package eu.elraro.babytracker.ui.lock

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the app has to be unlocked before it shows anything. Only consulted while the
 * lock is turned on in Settings. Locked when the process starts and again when the app
 * comes back after [GRACE] or more in the background. The widget, the tile and the
 * notifications are not affected (they show no more than the lock screen of the phone).
 */
@Singleton
class AppLock
    @Inject
    constructor() {
        private val state = MutableStateFlow(true)
        val locked: StateFlow<Boolean> = state.asStateFlow()

        private var backgroundedAt: Instant? = null

        /**
         * The system's PIN or pattern screen is another activity: leaving for it is not
         * leaving the app.
         */
        var authenticating = false

        fun unlock() {
            state.value = false
        }

        fun backgrounded(now: Instant) {
            if (!authenticating) backgroundedAt = now
        }

        fun foregrounded(now: Instant) {
            val since = backgroundedAt ?: return
            backgroundedAt = null
            if (!now.isBefore(since.plus(GRACE))) state.value = true
        }

        companion object {
            val GRACE: Duration = Duration.ofMinutes(1)
        }
    }

/**
 * Whether the recent-apps screen may show a picture of this activity. Before Android 13 the
 * only way to prevent it is to forbid every screenshot of the app.
 */
fun Activity.keepOutOfRecents(hidden: Boolean) {
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> setRecentsScreenshotEnabled(!hidden)
        hidden -> window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else -> window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/** The fingerprint (or another biometric) or, as an alternative, the phone's screen lock. */
object DeviceAuth {
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** False when the phone has no screen lock: then there is nothing to ask for. */
    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun prompt(
        activity: FragmentActivity,
        title: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
    ) {
        val callback =
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

                // Cancelled or locked out; a single wrong finger only shakes the dialog.
                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) = onFailure()
            }
        val info =
            BiometricPrompt.PromptInfo
                .Builder()
                .setTitle(title)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }
}

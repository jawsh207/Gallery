package app.roll.gallery.ui.locked

import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import app.roll.gallery.ui.LockQuestion
import app.roll.gallery.ui.components.rememberWithLocation
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.roll.gallery.R
import app.roll.gallery.data.Media
import app.roll.gallery.ui.GalleryViewModel
import app.roll.gallery.ui.components.rememberRequestLauncher

/** True when the phone has a PIN, pattern or password; the Locked folder needs one. */
fun Context.hasScreenLock(): Boolean = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/**
 * Shows Android's own unlock prompt (fingerprint, face, or the phone's PIN, pattern or
 * password) and calls [onUnlocked] if it's passed. Uses Android's built-in prompt directly, so
 * no extra library is needed; it needs the USE_BIOMETRIC permission. If the prompt can't be
 * shown at all, the folder just stays locked rather than closing the app.
 */
fun Context.askScreenLock(onUnlocked: () -> Unit) {
    runCatching { showScreenLockPrompt(onUnlocked) }
}

private fun Context.showScreenLockPrompt(onUnlocked: () -> Unit) {
    val prompt = BiometricPrompt.Builder(this)
        .setTitle(getString(R.string.locked_unlock_title))
        .setSubtitle(getString(R.string.locked_unlock_subtitle))
        .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        .build()
    prompt.authenticate(
        CancellationSignal(),
        mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onUnlocked()
            }
        },
    )
}

/**
 * Keeps what's on screen private while shown: no screenshots or screen recording, and a blank
 * preview in the recent apps list.
 */
@Composable
fun SecureWindow() {
    val window = (LocalContext.current as? Activity)?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/**
 * Something that moves photos into the Locked folder: Gallery copies them in, then Android asks
 * to delete the originals (unless Media management is on; see [LockQuestions]). If that's refused,
 * the copies are removed again. [onStarted] runs once the copying starts. Without the media
 * location permission the copies would lose where they were taken, for good once the originals
 * go, so that's settled first (see [rememberWithLocation]).
 */
@Composable
fun rememberMoveToLocked(viewModel: GalleryViewModel, onStarted: () -> Unit = {}): (List<Media>) -> Unit {
    val withLocation = rememberWithLocation(R.string.locked_no_location_title, R.string.locked_no_location_body, R.string.locked_no_location_go)
    return { items ->
        withLocation {
            viewModel.startLocking(items)
            onStarted()
        }
    }
}

/**
 * Has Android ask to delete the originals of photos copied into the Locked folder, one question
 * at a time, whichever screen they were moved from. Part of the whole app rather than of those
 * screens, which may have closed by the time the copying is done.
 */
@Composable
fun LockQuestions(viewModel: GalleryViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pending by remember { mutableStateOf<LockQuestion?>(null) }
    val request = rememberRequestLauncher { agreed ->
        pending?.let { viewModel.finishLocking(it, deleted = agreed) }
        pending = null
    }
    LaunchedEffect(viewModel, lifecycle) {
        viewModel.lockQuestions.collect { question ->
            // Android may not show a question from an app that isn't in front.
            lifecycle.withResumed {
                pending = question
                runCatching { request(question.requests) }.onFailure {
                    pending = null
                    viewModel.finishLocking(question, deleted = false)
                }
            }
            question.over.join()
        }
    }
}

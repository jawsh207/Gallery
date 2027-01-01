package app.roll.gallery

import android.content.res.Configuration
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.roll.gallery.ui.GalleryApp
import app.roll.gallery.ui.theme.GalleryTheme
import kotlin.concurrent.thread

/**
 * The app's only screen holder; everything inside it is drawn by [GalleryApp]. It opens from
 * the launcher, from Gallery's widgets and icon shortcuts (which name a screen to open), and
 * also handles other apps' requests: showing a file, or choosing photos and handing them back.
 * Each time it opens it publishes the icon shortcuts again (see [publishShortcuts]).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Off the main thread: it's a call into the system, and the shortcuts change rarely.
        if (savedInstanceState == null) thread { publishShortcuts(applicationContext) }
        setContent {
            GalleryTheme {
                GalleryApp(intent, finish = ::finishWith, finishEdited = ::finishEdited)
            }
        }
    }

    /** Light or dark mode changed while open: Android's bars need to follow, like the screens do by themselves. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    /**
     * Ends a request to edit, saying it was done and where the edit is ([uri]). A [new] file is
     * Gallery's own, so read access to it goes along; the original is the other app's already,
     * and Android doesn't let Gallery pass that on.
     */
    private fun finishEdited(uri: Uri, new: Boolean) {
        val result = Intent().setData(uri)
        if (new) result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        setResult(RESULT_OK, result)
        finish()
    }

    /**
     * Ends a request from another app. Chosen [uris] go back with read access to just those
     * files (the first as the result's address, all of them as clip data for apps that take
     * several); null cancels.
     */
    private fun finishWith(uris: List<Uri>?) {
        if (uris.isNullOrEmpty()) {
            setResult(RESULT_CANCELED)
        } else {
            val result = Intent().setData(uris.first()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            result.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            setResult(RESULT_OK, result)
        }
        finish()
    }
}

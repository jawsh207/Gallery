package app.roll.gallery.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.roll.gallery.R
import app.roll.gallery.data.canReadLocation

/**
 * Something that runs work which copies photos, making sure first that the copies can keep where
 * they were taken. Without the media location permission Android blanks that out of everything
 * Gallery reads, without saying so. The permission is asked for, and if it's refused a dialog
 * ([title], [body], and [go] to carry on anyway) leaves it to the user.
 */
@Composable
fun rememberWithLocation(@StringRes title: Int, @StringRes body: Int, @StringRes go: Int): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    var warning by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            waiting?.invoke()
            waiting = null
        } else {
            warning = waiting != null
        }
    }
    if (warning) {
        val close = {
            warning = false
            waiting = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton(onClick = {
                    val work = waiting
                    close()
                    work?.invoke()
                }) { Text(stringResource(go)) }
            },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return { work ->
        if (context.canReadLocation()) {
            work()
        } else {
            waiting = work
            permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }
}

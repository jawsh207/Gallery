package app.roll.gallery.ui.components

import android.widget.Toast
import app.roll.gallery.R
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.roll.gallery.ui.GalleryViewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.roll.gallery.data.Media
import app.roll.gallery.data.commonMimeType

/**
 * Something that shows Android's confirmation for a change (favorite, trash, delete) and calls
 * [onDone] with whether the user agreed. A change to very many items comes as several requests
 * (see [GalleryViewModel.favoriteRequest]), shown one after another; refusing one skips the rest
 * and counts as not agreeing. The library refreshes by itself afterwards, because the media store
 * announces the change.
 */
@Composable
fun rememberRequestLauncher(onDone: (Boolean) -> Unit = {}): (List<() -> IntentSender>) -> Unit {
    val done by rememberUpdatedState(onDone)
    val waiting = remember { ArrayDeque<() -> IntentSender>() }
    // The launcher's own callback shows the next request, so it's reached through this.
    val next = remember { arrayOf({}) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        when {
            it.resultCode != Activity.RESULT_OK -> {
                waiting.clear()
                done(false)
            }
            waiting.isEmpty() -> done(true)
            else -> next[0]()
        }
    }
    return remember(launcher) {
        next[0] = { launcher.launch(IntentSenderRequest.Builder(waiting.removeFirst()()).build()) }
        ({ requests ->
            waiting.clear()
            waiting.addAll(requests)
            if (waiting.isNotEmpty()) next[0]()
        })
    }
}

/**
 * Something that moves photos to the trash: Android's confirmation first, then, if agreed, a
 * message with Undo (from [viewModel]) and [onDone].
 */
@Composable
fun rememberTrash(viewModel: GalleryViewModel, onDone: () -> Unit = {}): (List<Media>) -> Unit {
    var pending by remember { mutableStateOf<List<Media>>(emptyList()) }
    val done by rememberUpdatedState(onDone)
    val request = rememberRequestLauncher { agreed ->
        if (agreed && pending.isNotEmpty()) {
            viewModel.trashed(pending)
            done()
        }
        pending = emptyList()
    }
    return remember(request) {
        { items ->
            pending = items
            request(viewModel.trashRequest(items, trash = true))
        }
    }
}

/**
 * Opens Android's share sheet for [items]. The receiving app gets read access to just these
 * files, through the grant flag and clip data (the share sheet's preview needs the clip data).
 * More than [MAX_HANDED_OVER] are refused with a message.
 */
fun Context.shareMedia(items: List<Media>) {
    if (items.isEmpty() || isTooMany(items.size)) return
    val uris = ArrayList(items.map { it.uri })
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    intent.type = commonMimeType(items.map { it.mimeType })
    intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null))
}

/**
 * The most items handed to another app at once. Their addresses all travel in one message between
 * apps, and Android closes an app that sends one too big.
 */
const val MAX_HANDED_OVER = 500

/** Whether [count] is more than can be handed over ([MAX_HANDED_OVER]); says so if it is. */
fun Context.isTooMany(count: Int): Boolean {
    if (count <= MAX_HANDED_OVER) return false
    Toast.makeText(this, getString(R.string.too_many_to_share, MAX_HANDED_OVER), Toast.LENGTH_LONG).show()
    return true
}

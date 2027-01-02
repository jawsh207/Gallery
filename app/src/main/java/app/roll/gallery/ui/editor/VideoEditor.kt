package app.roll.gallery.ui.editor

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.roll.gallery.data.videoLength
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import app.roll.gallery.ui.components.rememberWithLocation
import app.roll.gallery.ui.viewer.SystemBarsVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.Player
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import app.roll.gallery.R
import app.roll.gallery.data.Media
import app.roll.gallery.data.VIDEO_SPEEDS
import app.roll.gallery.data.VideoCrop
import app.roll.gallery.data.VideoEdits
import app.roll.gallery.data.centreCropNdc
import app.roll.gallery.data.editedLengthMs
import app.roll.gallery.data.formatDuration
import app.roll.gallery.ui.GalleryViewModel
import app.roll.gallery.ui.theme.GalleryTheme
import kotlinx.coroutines.delay

/**
 * The video editor: trim (drag the two ends), turn, cut to a shape, change the speed, take out
 * the sound, and save the frame on screen as a photo. The video plays the kept part on a loop
 * as you go, turned and with the cut-off parts dimmed. Save makes a new copy beside the
 * original (the original isn't changed), with a progress bar and Cancel.
 */
@Composable
fun VideoEditorScreen(viewModel: GalleryViewModel, media: Media, onClose: () -> Unit) {
    val context = LocalContext.current
    // Kept if Android closes Gallery while it's away, or starts this screen over.
    var edits by rememberSaveable(media.id, stateSaver = VideoEditsSaver) { mutableStateOf(VideoEdits()) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var confirmLeave by remember { mutableStateOf(false) }
    val making by viewModel.making.collectAsStateWithLifecycle()
    // Some videos don't say how long they are. Until that's worked out they play to their end.
    val length by produceState(media.durationMs, media.id) {
        if (media.durationMs <= 0) value = withContext(Dispatchers.IO) { videoLength(context, media) }
    }
    val duration = length.coerceAtLeast(1)
    val end = edits.endMs ?: if (length > 0) length else Long.MAX_VALUE
    // Those can't be played from the middle either, and so not cut at the start.
    var canCutStart by remember { mutableStateOf(true) }

    val player = remember(media.id) {
        ExoPlayer.Builder(context)
            // Takes turns with other apps' sound, or music would play over the video.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
            setMediaItem(MediaItem.fromUri(media.uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        // It pauses by itself when headphones are unplugged; the button has to follow.
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) canCutStart = player.isCurrentMediaItemSeekable
            }
        })
        onDispose { player.release() }
    }
    // Reading the original whole takes a permission, without which the copy has no location.
    val withLocation = rememberWithLocation(R.string.copy_no_location_title, R.string.copy_no_location_body, R.string.copy_no_location_go)
    // Stops, sound included, when the app leaves the screen.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
    LaunchedEffect(playing) { player.playWhenReady = playing }
    LaunchedEffect(edits.speed) { player.setPlaybackSpeed(edits.speed) }
    LaunchedEffect(edits.muted) { player.volume = if (edits.muted) 0f else 1f }
    // Plays only the kept part, round and round.
    LaunchedEffect(player, edits.startMs, end) {
        if (player.currentPosition !in edits.startMs..end) player.seekTo(edits.startMs)
        while (true) {
            position = player.currentPosition
            // The video can end a little before the length the media store gives.
            if (position >= end || player.playbackState == Player.STATE_ENDED) player.seekTo(edits.startMs)
            delay(50)
        }
    }

    val leave: () -> Unit = { if (edits.isUnchanged) onClose() else confirmLeave = true }
    val beside = controlsBeside()
    SystemBarsVisible(true)
    BackHandler(enabled = making == null, onBack = leave)
    BackHandler(enabled = making != null) { viewModel.cancelMaking() }

    GalleryTheme(darkTheme = true) {
        val picture: @Composable (Modifier) -> Unit = { place ->
            BoxWithConstraints(place.padding(16.dp), contentAlignment = Alignment.Center) {
                val turns = ((edits.quarterTurns % 4) + 4) % 4
                val sideways = turns % 2 == 1
                val videoRatio = media.width.toFloat().coerceAtLeast(1f) / media.height.toFloat().coerceAtLeast(1f)
                val shownRatio = if (sideways) 1f / videoRatio else videoRatio
                // The video's box, sized as it shows after turning; the view inside is turned to fit it.
                val boxRatio = shownRatio
                Box(
                    Modifier.aspectRatio(boxRatio, matchHeightConstraintsFirst = boxRatio < maxWidth / maxHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val w = if (sideways) maxHeight else maxWidth
                        val h = if (sideways) maxWidth else maxHeight
                        AndroidView(
                            factory = { TextureView(it).also { view -> player.setVideoTextureView(view) } },
                            modifier = Modifier
                                .size(w, h)
                                .graphicsLayer { rotationZ = 90f * turns },
                        )
                    }
                    CropShade(shownRatio, edits.crop)
                }
            }
        }
        val tools: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { playing = !playing }) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        stringResource(if (playing) R.string.pause else R.string.play),
                        tint = Color.White,
                    )
                }
                Text(
                    "${formatDuration(((position - edits.startMs) / edits.speed).toLong())} / ${formatDuration(editedLengthMs(duration, edits))}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { viewModel.saveFrame(media, player.currentPosition) }) {
                    Icon(Icons.Outlined.AddPhotoAlternate, stringResource(R.string.video_save_frame), tint = Color.White)
                }
                IconButton(onClick = { edits = edits.copy(quarterTurns = (edits.quarterTurns + 1) % 4) }) {
                    Icon(Icons.Outlined.Rotate90DegreesCw, stringResource(R.string.edit_rotate), tint = Color.White)
                }
            }
            RangeSlider(
                value = edits.startMs.toFloat()..end.coerceAtMost(duration).toFloat(),
                enabled = length > 0,
                onValueChange = { range ->
                    val start = if (canCutStart) range.start.toLong() else 0L
                    val stop = range.endInclusive.toLong().coerceAtLeast(start + MIN_LENGTH_MS).coerceAtMost(duration)
                    edits = edits.copy(startMs = start.coerceAtMost(stop - MIN_LENGTH_MS).coerceAtLeast(0), endMs = if (stop >= duration) null else stop)
                },
                onValueChangeFinished = { player.seekTo(edits.startMs) },
                valueRange = 0f..duration.toFloat(),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Column(
                // Beside the picture, all the controls scroll together.
                if (beside) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().height(150.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ChipRow(VideoCrop.entries, edits.crop, { stringResource(cropName(it)) }) { edits = edits.copy(crop = it) }
                ChipRow(VIDEO_SPEEDS, edits.speed, { stringResource(R.string.video_speed, it.toString().removeSuffix(".0")) }) { edits = edits.copy(speed = it) }
                Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.video_mute), color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = edits.muted, onCheckedChange = { edits = edits.copy(muted = it) })
                }
            }
        }
        Column(Modifier.fillMaxSize().background(Color.Black).displayCutoutPadding().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = leave) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel), tint = Color.White) }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        playing = false
                        withLocation { viewModel.saveVideoEdits(media, edits) { if (it) onClose() } }
                    },
                    enabled = !edits.isUnchanged && making == null,
                    modifier = Modifier.padding(end = 8.dp),
                ) { Text(stringResource(R.string.save_copy)) }
            }

            if (beside) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    picture(Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.width(CONTROLS_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                    ) { tools() }
                }
            } else {
                picture(Modifier.weight(1f).fillMaxWidth())
                tools()
            }
        }
        making?.let { progress ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.video_saving)) },
                text = { LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth()) },
                confirmButton = {},
                dismissButton = { TextButton(onClick = viewModel::cancelMaking) { Text(stringResource(R.string.cancel)) } },
            )
        }
        if (confirmLeave) {
            AlertDialog(
                onDismissRequest = { confirmLeave = false },
                title = { Text(stringResource(R.string.edit_discard_title)) },
                text = { Text(stringResource(R.string.edit_discard_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmLeave = false
                        onClose()
                    }) { Text(stringResource(R.string.discard)) }
                },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.keep_editing)) } },
            )
        }
    }
}

/** Keeps a video's edits with the screen's saved state. */
private val VideoEditsSaver = listSaver<VideoEdits, Any?>(
    save = { listOf(it.startMs, it.endMs, it.quarterTurns, it.crop.name, it.muted, it.speed) },
    restore = { VideoEdits(it[0] as Long, it[1] as Long?, it[2] as Int, VideoCrop.valueOf(it[3] as String), it[4] as Boolean, it[5] as Float) },
)

/** The shortest a trimmed video can be. */
private const val MIN_LENGTH_MS = 500L

/** A row of chips to pick one of [options]. */
@Composable
private fun <T> ChipRow(options: List<T>, selected: T, name: @Composable (T) -> String, onPick: (T) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { option ->
            FilterChip(selected = option == selected, onClick = { onPick(option) }, label = { Text(name(option)) })
        }
    }
}

/** The name of a video shape. */
private fun cropName(crop: VideoCrop): Int = when (crop) {
    VideoCrop.Original -> R.string.edit_aspect_original
    VideoCrop.Square -> R.string.shape_square
    VideoCrop.Wide -> R.string.video_crop_wide
    VideoCrop.Tall -> R.string.video_crop_tall
    VideoCrop.FourThree -> R.string.video_crop_four_three
}

/** Dims what [crop] cuts off a video whose shape (after turning) is [ratio]. */
@Composable
private fun CropShade(ratio: Float, crop: VideoCrop) {
    if (crop.ratio == null) return
    Canvas(Modifier.fillMaxSize()) {
        // Same maths as saving, in Media3's -1 to 1 frame.
        val (l, r, b, t) = centreCropNdc((ratio * 1000).toInt(), 1000, crop.ratio).toList()
        val left = (l + 1) / 2 * size.width
        val right = (r + 1) / 2 * size.width
        val top = (1 - t) / 2 * size.height
        val bottom = (1 - b) / 2 * size.height
        val shade = Color.Black.copy(alpha = 0.6f)
        drawRect(shade, Offset.Zero, Size(size.width, top))
        drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(shade, Offset(0f, top), Size(left, bottom - top))
        drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
    }
}

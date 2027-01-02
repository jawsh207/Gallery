package app.roll.gallery.data

import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** The frame of a made video: width and height in pixels. */
enum class VideoShape(val width: Int, val height: Int) {
    Landscape(1920, 1080),
    Portrait(1080, 1920),
    Square(1080, 1080),
}

/** One step of a made video: a photo shown for [photoMs], or a whole video clip. */
data class Shot(val media: Media, val photoMs: Long)

/**
 * Makes videos on the phone with Media3's Transformer (the open-source AndroidX media library),
 * encoding with the phone's own video encoder. Photos become stills of a set length and clips
 * play in full, one after another, each fitted into the frame ([fill] crops to fill it instead
 * of leaving black bars). Clips keep their sound, and [music] (any audio file) can play
 * underneath, repeating if it's shorter than the video and cut off at the end if longer.
 * [onProgress] gets 0 to 1 as it goes. Returns the finished file in the app's cache, or null if
 * it failed.
 */
@OptIn(UnstableApi::class)
suspend fun makeVideo(
    context: Context,
    shots: List<Shot>,
    shape: VideoShape,
    fill: Boolean,
    music: Uri?,
    onProgress: (Float) -> Unit,
): File? = withContext(Dispatchers.Main) {
    // Transformer must be started and watched from a thread with a Looper; the main one is.
    val output = File(context.cacheDir, "making/${System.nanoTime()}.mp4").apply { parentFile?.mkdirs() }
    val frame = Presentation.createForWidthAndHeight(
        shape.width, shape.height,
        if (fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT,
    )
    // A clip that doesn't say how long it is can't be joined to others, or have silence made for it,
    // so it's given the length worked out for it, and a moment more for its last picture to show.
    val lengths = withContext(Dispatchers.IO) {
        shots.map { it.media }.distinct().filter { it.isVideo && it.durationMs <= 0 }.associate { it.id to videoLength(context, it) }
    }
    val items = shots.map { shot ->
        val media = shot.media
        val item = if (media.isVideo) {
            val length = lengths[media.id] ?: 0
            MediaItem.Builder().setUri(media.uri)
                .apply { if (length > 0) setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(length + 1000 / FRAME_RATE).build()) }
                .build()
        } else {
            MediaItem.Builder().setUri(media.uri).setImageDurationMs(shot.photoMs).build()
        }
        EditedMediaItem.Builder(item)
            .apply { if (!media.isVideo) setFrameRate(FRAME_RATE) }
            .setEffects(Effects(emptyList(), listOf(frame)))
            .build()
    }
    val hdr = withContext(Dispatchers.IO) { shots.map { it.media }.distinct().count { it.isVideo && isHdrVideo(context, it) } }
    val pictures = EditedMediaItemSequence.Builder(items)
        // Each part must have sound if any has. Stills have none and neither do some clips, so a
        // silent track is made for those.
        .experimentalSetForceAudioTrack(shots.any { it.media.isVideo } || music != null)
        .build()
    val sequences = buildList {
        add(pictures)
        if (music != null) {
            val song = EditedMediaItem.Builder(MediaItem.fromUri(music)).setRemoveVideo(true).build()
            add(EditedMediaItemSequence.Builder(song).setIsLooping(true).build())
        }
    }
    val composition = Composition.Builder(sequences)
        // HDR clips can't be joined to anything else as they are, so they're made ordinary.
        .apply { if (hdr in 1 until shots.map { it.media }.distinct().size) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL) }
        .build()
    runTransformer(context, composition, output, onProgress)
}

/** Whether the video [media] is HDR (HLG or PQ, as phones film it). */
private fun isHdrVideo(context: Context, media: Media): Boolean {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, media.uri)
        val transfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
        transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084
    } catch (_: Exception) {
        false
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * Runs Transformer on [composition] into [output] (H.264 video, AAC sound) on the main thread,
 * which it needs, reporting 0 to 1 to [onProgress]. Returns [output], or null if it failed (the
 * file is then removed). Cancelling the caller stops it.
 */
@OptIn(UnstableApi::class)
internal suspend fun runTransformer(
    context: Context,
    composition: Composition,
    output: File,
    onProgress: (Float) -> Unit,
): File? = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation ->
        val handler = Handler(Looper.getMainLooper())
        val progress = ProgressHolder()
        lateinit var transformer: Transformer
        val poll = object : Runnable {
            override fun run() {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(progress.progress / 100f)
                handler.postDelayed(this, 300)
            }
        }
        transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacks(poll)
                    onProgress(1f)
                    if (continuation.isActive) continuation.resume(output)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    handler.removeCallbacks(poll)
                    output.delete()
                    if (continuation.isActive) continuation.resume(null)
                }
            })
            .build()
        continuation.invokeOnCancellation {
            handler.post {
                handler.removeCallbacks(poll)
                transformer.cancel()
                output.delete()
            }
        }
        transformer.start(composition, output.absolutePath)
        handler.post(poll)
    }
}

/** Frames per second for photos in a made video. */
private const val FRAME_RATE = 30

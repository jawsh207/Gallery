package app.roll.gallery.ui.create

import android.content.Context
import android.net.Uri
import app.roll.gallery.R
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Runs the making and saving of videos and collages, one at a time. It belongs to the app rather
 * than to a screen: a widget or icon shortcut opens Gallery afresh, which would otherwise end a
 * long video part way without a word. Whichever screen is open can follow it or stop it. Only
 * used on the main thread.
 */
object Making {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    private val _progress = MutableStateFlow<Float?>(null)

    /** How far it is (0 to 1), or null when nothing is being made. */
    val progress: StateFlow<Float?> = _progress

    private val _finished = MutableSharedFlow<Int>(extraBufferCapacity = 4)

    /** What to say about each one as it ends (a string resource), unless it was stopped. */
    val finished: SharedFlow<Int> = _finished

    /**
     * Runs [make], which returns whether it was saved, then says [done] or that it failed. With
     * [keepGoing] a foreground job keeps the app running meanwhile ([MakingService]), since Android
     * soon freezes an app that has left the screen. Stops whatever was being made before.
     */
    fun start(context: Context, done: Int, keepGoing: Boolean = true, make: suspend () -> Boolean): Deferred<Boolean> {
        job?.cancel()
        lateinit var mine: Deferred<Boolean>
        mine = scope.async(start = CoroutineStart.LAZY) {
            _progress.value = 0f
            if (keepGoing) MakingService.start(context)
            val saved = try {
                make()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                // Cancelled by the next one starting, it mustn't stop that one's.
                if (job == null || job === mine) {
                    _progress.value = null
                    if (keepGoing) MakingService.stop(context)
                }
            }
            _finished.emit(if (saved) done else R.string.made_failed)
            saved
        }
        job = mine
        mine.start()
        return mine
    }

    /** Notes that what's being made is [progress] done, 0 to 1. */
    fun report(context: Context, progress: Float) {
        _progress.value = progress
        MakingService.update(context, progress)
    }

    /** Stops part way; nothing is saved. */
    fun cancel() {
        job?.cancel()
        job = null
        _progress.value = null
    }

    /**
     * Saves the finished video [file] with [save] and removes it from the cache. Copying a big one
     * takes a while and can't be stopped part way, so if Cancel was pressed meanwhile, what it
     * saved is taken away again. Returns whether it's saved.
     */
    suspend fun keep(context: Context, file: File, save: (File) -> Uri?): Boolean {
        var saved: Uri? = null
        try {
            withContext(Dispatchers.IO) { saved = save(file) }
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                saved?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            }
            throw e
        } finally {
            file.delete()
        }
        return saved != null
    }
}

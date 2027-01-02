package app.roll.gallery.recognition

import app.roll.gallery.data.isLong
import app.roll.gallery.data.readScale
import android.util.Log
import androidx.work.await
import app.roll.gallery.data.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.roll.gallery.data.EditRenderer
import app.roll.gallery.data.MediaStoreSource
import app.roll.gallery.data.Media
import android.graphics.Bitmap
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

/**
 * Looks at every photo that hasn't been looked at yet (or has changed since), in the
 * background: reads its text into the [TextIndex], finds its faces for the [FaceIndex], and
 * fingerprints it for searching by description in the [DescriptionIndex], whichever are turned
 * on. Faces are also checked with the description model for animals' faces ([AnimalCheck]),
 * which the face finder sometimes takes for people's. Newest photos go first. Each photo is
 * decoded once and shared by the models that need it, at a good size for text and faces, or small
 * when only a description is needed. Only the models with work left are loaded, and the cores are
 * shared between them; one that can't be loaded is left out, and the others carry on. Each model
 * works through its own queue at its own pace, with a few photos decoded ahead, so the quick ones
 * aren't held up by the slow ones; each uses 2 processor cores, or a share of the performance
 * cores while the phone is charging. Results are saved in small batches, so stopping part way
 * loses little, and progress is reported after each batch so Settings can update its counts. A
 * photo that can't be looked at is tried again on later runs, a few times ([ScanFailures]). It
 * becomes a foreground job, with a notification, as soon as Gallery is open (Android allows it no
 * sooner), so Android doesn't stop it after 10 minutes. Android runs it when its conditions are
 * met (by default only while charging) and stops it when they aren't.
 * With only some photos shared with Gallery, it looks at those.
 * Videos and the Locked folder are never looked at. Only one run works at a time: the regular
 * one and the one started now can both be due at once, and would do the same photos twice.
 */
class RecognitionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = running.withLock { look() }

    /** One run, with the others kept waiting. */
    private suspend fun look(): Result {
        val context = applicationContext
        fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val seesAll = granted(Manifest.permission.READ_MEDIA_IMAGES)
        if (!seesAll && !granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) return Result.success()
        // The settings as they are now, which may have changed since this run was scheduled.
        val settings = AppSettings(context)
        val readText = settings.readText.first()
        val findFaces = settings.findPeople.first()
        val describe = settings.describePhotos.first()
        if (!readText && !findFaces && !describe) return Result.success()

        // No answer isn't the same as no photos: carrying on would throw away everything found.
        val library = try {
            MediaStoreSource(context).load()
        } catch (_: Exception) {
            return Result.retry()
        }
        val photos = library.items.filter { !it.isVideo }
        // What was found in a trashed photo is kept, as it may come back; it isn't looked at there.
        val ids = (library.items + library.trash).mapTo(HashSet()) { it.id }
        val textIndex = TextIndex(context)
        val faceIndex = FaceIndex(context)
        val descriptionIndex = DescriptionIndex(context)
        val failures = ScanFailures(context).apply { keepOnly { it in ids } }
        // Long screenshots were once read too small to find anything in, so those are read again.
        val long = photos.filter { it.height > it.width && isLong(it.width, it.height) }.mapTo(HashSet()) { it.id }
        val knownText = if (readText) textIndex.dropOnce(textIndex.load(), long) else emptyMap()
        val knownFaces = if (findFaces) faceIndex.load() else emptyMap()
        val knownDescriptions = if (describe) descriptionIndex.load() else emptyMap()
        // Tidy up: forget photos that are gone and drop repeated lines. With only some photos
        // shared, the others aren't gone, and may be shared again.
        fun gone(id: Long) = seesAll && id !in ids
        if (readText && knownText.keys.any(::gone)) textIndex.rewrite(knownText.values.filter { it.id in ids })
        if (findFaces && knownFaces.keys.any(::gone)) faceIndex.rewrite(knownFaces.values.filter { it.id in ids })
        if (describe && knownDescriptions.keys.any(::gone)) {
            descriptionIndex.rewrite(knownDescriptions.filterKeys { it in ids })
        }

        // What can be looked for; less once a model turns out not to load.
        var canRead = readText
        var canFind = findFaces
        var canDescribe = describe
        var canCheck = findFaces
        fun needsText(photo: Media) = canRead && knownText[photo.id]?.modifiedAt != photo.modifiedAt
        // Photos whose faces weren't checked for animals (found before the check existed, or when
        // it couldn't be loaded) are looked at once more, as long as they can be checked now.
        fun needsFaces(photo: Media) = canFind && knownFaces[photo.id].let {
            it == null || it.modifiedAt != photo.modifiedAt || (canCheck && !it.checked)
        }
        fun needsDescription(photo: Media) = canDescribe && knownDescriptions[photo.id]?.first != photo.modifiedAt
        // Newest first: those are the photos most likely to be searched for.
        fun waiting() = photos.filter { needsText(it) || needsFaces(it) || needsDescription(it) }.sortedByDescending { it.takenAt }
        var queue = waiting()
        if (queue.isEmpty()) return Result.success()

        // Only the models with something left to do are loaded, and the cores are shared out
        // between them, since they all run at once: every performance core while plugged in
        // (where speed matters more than battery), 2 each otherwise.
        val textWork = queue.any(::needsText)
        val faceWork = queue.any(::needsFaces)
        val describeWork = queue.any(::needsDescription)
        val charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true
        val active = listOf(textWork, faceWork, describeWork).count { it }
        val share = if (charging) (performanceCores() / active).coerceAtLeast(1) else BATTERY_THREADS
        // Reading text is the slowest, so it gets any cores left over.
        val textThreads = if (charging) (performanceCores() - share * (active - 1)).coerceAtLeast(1) else BATTERY_THREADS
        val reader = if (textWork) load("text reader") { Recognizers.textReader(context, textThreads) } else null
        val finder = if (faceWork) load("face finder") { Recognizers.faceFinder(context, share) } else null
        val describer = if (describeWork) load("describer") { Recognizers.imageDescriber(context, share) } else null
        // Faces are checked for animals with the description model: the one already loaded for
        // descriptions if there is one (it can be used from two lanes at once), else its own.
        val checkImages = if (finder != null) describer ?: load("describer") { Recognizers.imageDescriber(context, share) } else null
        val animalCheck = checkImages?.let { images ->
            load("animal check") { Recognizers.textDescriber(context).use { AnimalCheck(images, it) } }
        }
        fun closeModels() {
            reader?.close()
            finder?.close()
            describer?.close()
            if (checkImages !== describer) checkImages?.close()
        }
        canRead = reader != null
        canFind = finder != null
        canDescribe = describer != null
        canCheck = animalCheck != null
        // Without a model, photos that were only waiting for that one aren't loaded for nothing.
        queue = waiting()
        if (queue.isEmpty()) {
            closeModels()
            return Result.success()
        }

        val notifications = ScanNotification(context, queue.size)
        // A foreground job isn't stopped after Android's usual 10 minutes for background work.
        // Android only allows becoming one while Gallery is open, so it's tried again after each
        // batch until it works: a run that started with Gallery closed moves to the foreground
        // the next time Gallery is opened.
        val inForeground = java.util.concurrent.atomic.AtomicBoolean(false)
        suspend fun tryForeground(done: Int) {
            if (inForeground.get()) return
            try {
                setForeground(notifications.foregroundInfo(done))
                inForeground.set(true)
            } catch (_: IllegalStateException) {
            }
        }
        tryForeground(0)

        val renderer = EditRenderer(context)
        val batches = AtomicInteger()
        // Photos every model that wanted them is done with. Counted together, as a model with few
        // photos to look at would otherwise hold the progress shown at its own small number.
        val finished = AtomicInteger()
        val lanes = ArrayList<Lane<*>>()
        try {
            coroutineScope {
                // Each model works through the photos at its own pace, so a quick one isn't
                // held up by a slow one; each has its own few decoded photos waiting.
                val text = reader?.let { r ->
                    lane(lanes, ScanKind.Text, failures, { r.read(it) }) { done ->
                        textIndex.append(done.map { (p, t) -> IndexEntry(p.id, p.modifiedAt, t.orEmpty()) })
                    }
                }
                val faces = finder?.let { f ->
                    lane(lanes, ScanKind.Faces, failures, { bitmap -> f.find(bitmap).let { found -> animalCheck?.mark(bitmap, found) ?: found } }) { done ->
                        faceIndex.append(done.map { (p, found) -> FaceEntry(p.id, p.modifiedAt, found.orEmpty(), checked = animalCheck != null) })
                    }
                }
                val fingerprints = describer?.let { d ->
                    lane(lanes, ScanKind.Description, failures, { packFingerprint(d.describe(it)) }) { done ->
                        descriptionIndex.append(done.map { (p, f) -> Triple(p.id, p.modifiedAt, f) })
                    }
                }
                lanes.forEach { lane ->
                    lane.onBatch = {
                        setProgress(workDataOf(PROGRESS to batches.incrementAndGet()))
                        val done = finished.get()
                        if (inForeground.get()) notifications.update(done) else tryForeground(done)
                    }
                }
                try {
                    for (photo in queue) {
                        if (isStopped) break
                        val wanted = listOfNotNull(
                            text?.takeIf { needsText(photo) },
                            faces?.takeIf { needsFaces(photo) },
                            fingerprints?.takeIf { needsDescription(photo) },
                        )
                        if (wanted.isEmpty()) continue
                        val bitmap = withContext(Dispatchers.IO) {
                            runCatching {
                                // Text and faces need the photo at a good size; a description
                                // only needs 224 pixels, and a photo loaded that small is
                                // much quicker (the decoder skips most of the detail).
                                if (needsText(photo) || needsFaces(photo)) renderer.decodeToRead(photo, MAX_SIDE) else renderer.decode(photo, DESCRIBE_SIDE)
                            }.getOrNull()
                        }
                        val shared = SharedBitmap(bitmap, wanted.size) { finished.incrementAndGet() }
                        wanted.forEach { it.photos.send(Scan(photo, shared)) }
                    }
                } finally {
                    lanes.forEach { it.photos.close() }
                }
            }
        } finally {
            closeModels()
            notifications.cancel()
        }
        return Result.success()
    }

    /** Opens a model with [open], or null if it can't be, so that the others can still work. */
    private fun <T> load(name: String, open: () -> T): T? =
        runCatching(open).onFailure { Log.w("Recognition", "The $name couldn't be loaded", it) }.getOrNull()

    /** One photo on its way to a model, with the decoded picture it shares with the others. */
    private class Scan(val photo: Media, val image: SharedBitmap)

    /** A decoded photo shared by several models; freed once the last of them is done with it. */
    private class SharedBitmap(val bitmap: Bitmap?, users: Int, private val onDone: () -> Unit) {
        private val left = AtomicInteger(users)

        fun release() {
            if (left.decrementAndGet() == 0) {
                bitmap?.recycle()
                onDone()
            }
        }
    }

    /** One model's queue of photos. */
    private class Lane<T>(val photos: Channel<Scan>) {
        var onBatch: suspend () -> Unit = {}
    }

    /**
     * Starts a model working through its own queue for [kind]: [look] runs on each photo, and
     * results are handed to [save] every [BATCH] photos and at the end, even when the work is
     * being stopped. A photo that failed is left out, so a later run tries it again, until
     * [failures] says to give up; then it's saved as having nothing in it (null).
     */
    private fun <T> CoroutineScope.lane(
        lanes: MutableList<Lane<*>>,
        kind: ScanKind,
        failures: ScanFailures,
        look: (Bitmap) -> T,
        save: (List<Pair<Media, T?>>) -> Unit,
    ): Lane<T> {
        val lane = Lane<T>(Channel(AHEAD))
        lanes += lane
        launch(Dispatchers.Default) {
            val found = ArrayList<Pair<Media, T?>>()
            fun saveFound() {
                // Counted as they're saved, or a run that was stopped would count twice.
                save(found.filter { (photo, result) -> result != null || failures.failed(kind, photo.id, photo.modifiedAt) })
                failures.save()
                found.clear()
            }
            try {
                for (scan in lane.photos) {
                    val result = scan.image.bitmap?.let { runCatching { look(it) }.getOrNull() }
                    scan.image.release()
                    found += scan.photo to result
                    if (found.size >= BATCH) {
                        saveFound()
                        lane.onBatch()
                    }
                }
            } finally {
                withContext(NonCancellable) { saveFound() }
            }
        }
        return lane
    }

    /** Starting, re-scheduling and stopping the work. */
    companion object {
        private const val PERIODIC = "recognition"
        private const val NOW = "recognition-now"
        // Names used before faces were added; cancelled so old schedules don't linger.
        private val OLD_NAMES = listOf("text-index", "text-index-now")
        // Held by the run at work, and while what was found is cleared.
        private val running = Mutex()
        private const val PROGRESS = "batches"
        private const val BATTERY_THREADS = 2
        private const val BATCH = 20
        // Photos decoded ahead for each model: enough to keep it busy, few enough for memory.
        private const val AHEAD = 3
        // Big enough for TinyCLIP's 224-pixel square from most photos' shorter side.
        private const val DESCRIBE_SIDE = 448
        // Photos are looked at no bigger than this on their longer side: plenty for text and
        // faces, quick to decode. Long screenshots are bigger (see [readScale]).
        private const val MAX_SIDE = 1280

        /** The names the work is scheduled under; screens watch them for progress. */
        val WORK_NAMES = listOf(PERIODIC, NOW)

        /**
         * Makes sure the work happens for what's turned on ([readText], [findFaces], [describe]):
         * once soon, and again every 12 hours for new photos, only while charging if [onlyWhileCharging].
         * With none of them on, it stops instead. What was found by the ones turned off is deleted.
         * [restart] is for when the settings changed: every run is stopped and waited for first,
         * so one under way can't add back what's being deleted.
         */
        suspend fun schedule(
            context: Context,
            readText: Boolean,
            findFaces: Boolean,
            describe: Boolean,
            onlyWhileCharging: Boolean,
            restart: Boolean,
        ) {
            val work = WorkManager.getInstance(context)
            OLD_NAMES.forEach(work::cancelUniqueWork)
            fun forget() {
                val failures = ScanFailures(context)
                if (!readText) { TextIndex(context).clear(); failures.forget(ScanKind.Text) }
                if (!findFaces) { FaceIndex(context).clear(); failures.forget(ScanKind.Faces) }
                if (!describe) { DescriptionIndex(context).clear(); failures.forget(ScanKind.Description) }
                failures.save()
            }
            if (restart) {
                WORK_NAMES.forEach { work.cancelUniqueWork(it).await() }
                running.withLock { forget() }
            } else {
                forget()
            }
            if (!readText && !findFaces && !describe) {
                WORK_NAMES.forEach(work::cancelUniqueWork)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiresCharging(onlyWhileCharging)
                .setRequiresBatteryNotLow(true)
                .build()
            work.enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<RecognitionWorker>(12, TimeUnit.HOURS)
                    // The one started now does the first round.
                    .setInitialDelay(12, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .build(),
            )
            // A run under way is kept; after a change of settings there's none left.
            work.enqueueUniqueWork(
                NOW,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RecognitionWorker>().setConstraints(constraints).build(),
            )
        }
    }
}

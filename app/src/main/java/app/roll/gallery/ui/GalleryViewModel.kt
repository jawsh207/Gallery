package app.roll.gallery.ui

import kotlinx.coroutines.currentCoroutineContext
import app.roll.gallery.data.foldCase
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import app.roll.gallery.ui.create.Making
import kotlinx.coroutines.Deferred
import app.roll.gallery.data.PhotoDates
import kotlinx.coroutines.NonCancellable
import app.roll.gallery.ui.access.PhotoAccess
import app.roll.gallery.ui.access.photoAccess
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import app.roll.gallery.ui.locked.LockQuestions
import android.os.Process
import android.os.SystemClock
import app.roll.gallery.data.PendingLocks
import app.roll.gallery.data.Replacing
import app.roll.gallery.data.clearLeftovers
import app.roll.gallery.recognition.PhraseCache
import kotlinx.coroutines.CoroutineScope
import app.roll.gallery.data.EditBackups
import app.roll.gallery.data.fileChecksum
import app.roll.gallery.recognition.parseDescriptionLine
import app.roll.gallery.recognition.parseFaceLine
import app.roll.gallery.recognition.parseIndexLine
import app.roll.gallery.widgets.PhotoWidget
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onEach
import android.app.Application
import android.net.Uri
import android.content.IntentSender
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.roll.gallery.data.CameraDetails
import app.roll.gallery.data.Library
import app.roll.gallery.data.Media
import app.roll.gallery.R
import app.roll.gallery.data.MediaStoreSource
import app.roll.gallery.data.MediaWriter
import app.roll.gallery.recognition.TextIndex
import app.roll.gallery.recognition.RecognitionWorker
import app.roll.gallery.data.CollectionTile
import app.roll.gallery.data.AlbumPrefs
import app.roll.gallery.data.AlbumSort
import app.roll.gallery.data.setTakenAt
import app.roll.gallery.data.Cell
import app.roll.gallery.data.CollageShape
import app.roll.gallery.data.CreationWriter
import app.roll.gallery.data.Shot
import app.roll.gallery.data.VideoShape
import app.roll.gallery.data.makeVideo
import app.roll.gallery.data.VideoEdits
import app.roll.gallery.data.exportVideo
import app.roll.gallery.data.videoFrame
import app.roll.gallery.data.orderTiles
import app.roll.gallery.recognition.DescriptionIndex
import app.roll.gallery.recognition.TextDescriber
import app.roll.gallery.recognition.bestMatches
import app.roll.gallery.recognition.Thing
import app.roll.gallery.recognition.OTHER_PHRASES
import app.roll.gallery.recognition.sortIntoThings
import app.roll.gallery.recognition.FaceEntry
import app.roll.gallery.recognition.FaceIndex
import app.roll.gallery.recognition.PeopleNames
import app.roll.gallery.recognition.FaceMark
import app.roll.gallery.recognition.PeopleEdits
import app.roll.gallery.recognition.PeopleEditsStore
import app.roll.gallery.recognition.migrateNames
import app.roll.gallery.recognition.markOf
import app.roll.gallery.recognition.Person
import app.roll.gallery.recognition.Recognizers
import app.roll.gallery.recognition.buildPeople
import app.roll.gallery.recognition.searchableText
import androidx.work.WorkManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.merge
import app.roll.gallery.data.LockedFolder
import kotlinx.coroutines.flow.combine
import app.roll.gallery.data.EditRenderer
import app.roll.gallery.data.Edits
import android.graphics.Bitmap
import app.roll.gallery.data.DuplicateGroup
import app.roll.gallery.data.findDuplicates
import app.roll.gallery.data.hashPhoto
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import app.roll.gallery.data.MotionVideo
import app.roll.gallery.data.readMotionVideo
import app.roll.gallery.data.AppSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.roll.gallery.data.readCameraDetails
import app.roll.gallery.util.contentChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** A short message for the user, with something [undo] can reverse if there is one. */
data class Message(val text: String, val undo: Undo? = null)

/** What Undo on a message reverses. */
sealed interface Undo {
    /** Items just trashed: Undo takes them out again. */
    data class Untrash(val items: List<Media>) : Undo

    /** Items just moved into another album: Undo moves each back to its old folder ([paths], by id). */
    data class MoveBack(val paths: Map<Long, String>, val items: List<Media>) : Undo

    /** Locked folder copies of items just moved in: Undo moves them back out. */
    data class Unlock(val items: List<Media>) : Undo
}

/**
 * Holds the library for every screen and builds the change requests they send. The library
 * reloads whenever anything in Android's media store changes, so photos taken, deleted or
 * edited in other apps show up here by themselves.
 */
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val source = MediaStoreSource(app)
    private val writer = MediaWriter(app)
    private val settings = AppSettings(app)

    /** Whether the Photos tab shows "On this day" memories. */
    val showMemories: StateFlow<Boolean> = settings.showMemories
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Turns memories on or off. */
    fun setShowMemories(show: Boolean) {
        viewModelScope.launch { settings.setShowMemories(show) }
    }

    /** Whether text in photos is read for search. */
    val readText: StateFlow<Boolean> = settings.readText.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Whether reading text waits for charging. */
    val readTextOnlyCharging: StateFlow<Boolean> = settings.readTextOnlyCharging.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Turns reading text on (and starts it) or off (stopping it and forgetting what was read). */
    fun setReadText(on: Boolean) {
        viewModelScope.launch { settings.setReadText(on) }
    }

    /** Sets whether reading text waits for charging, and re-schedules it. */
    fun setReadTextOnlyCharging(on: Boolean) {
        viewModelScope.launch { settings.setReadTextOnlyCharging(on) }
    }

    /** Whether faces are found and grouped into people. */
    val findPeople: StateFlow<Boolean> = settings.findPeople.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Turns finding people on (and starts it) or off (stopping it and forgetting the faces found). */
    fun setFindPeople(on: Boolean) {
        viewModelScope.launch { settings.setFindPeople(on) }
    }

    private val textIndex = TextIndex(app)
    private val faceIndex = FaceIndex(app)
    private val peopleNames = PeopleNames(app)
    private val peopleEditsStore = PeopleEditsStore(app)
    // Corrections are saved one at a time, and each save writes the newest, so a quick second
    // change can't be overwritten by the first.
    private val editSaving = Mutex()
    private val recovering = Mutex()
    private val _photoText = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val _textAsRead = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val _faces = MutableStateFlow<Map<Long, FaceEntry>>(emptyMap())
    private val _edits = MutableStateFlow(PeopleEdits())
    @Volatile private var editsLoaded = false

    /** The text read in each photo so far, lower-cased for searching, by photo id. */
    val photoText: StateFlow<Map<Long, String>> = _photoText

    /** The text read in each photo, as read (lines and capitals kept), for copying. */
    val textAsRead: StateFlow<Map<Long, String>> = _textAsRead

    /** The faces found so far, by photo id, including photos found to have none. */
    val faces: StateFlow<Map<Long, FaceEntry>> = _faces

    /** The corrections made to People: tags, names, "not them" and "not a person". */
    val peopleEdits: StateFlow<PeopleEdits> = _edits

    // Whether what the background work found has been read from storage yet.
    private val indexesRead = MutableStateFlow(false)

    // Every photo and video in the library, by id; null until it has loaded.
    private val inLibrary = MutableStateFlow<Set<Long>?>(null)

    // Photos with known faces that aren't in the library now: trashed, locked or deleted since
    // they were looked at. Kept apart so that a new photo doesn't mean grouping everyone again.
    private val goneWithFaces = combine(_faces, inLibrary) { faces, there ->
        there?.let { faces.keys.filterTo(HashSet()) { id -> id !in it } }
    }.distinctUntilChanged()

    // Everyone, and whether that's from the real faces rather than from before they were read.
    private val peopleFound: StateFlow<Pair<List<Person>, Boolean>> =
        combine(_faces, _edits, indexesRead, goneWithFaces) { faces, edits, read, gone ->
            (if (gone.isNullOrEmpty()) faces else faces.filterKeys { it !in gone }) to (edits to (read && gone != null))
        }
            .debounce(300)
            .map { (faces, rest) -> buildPeople(faces, rest.first) to rest.second }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<Person>() to false)

    /** Everyone found in the photos, worked out again whenever faces or corrections change. */
    val people: StateFlow<List<Person>> = peopleFound.map { it.first }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Whether [people] has been worked out yet, so someone missing from it really isn't there. */
    val peopleReady: StateFlow<Boolean> = peopleFound.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** What search matches each photo against beyond its name and date: its text and its people's names. */
    val searchText: StateFlow<Map<Long, String>> = combine(_photoText, people) { text, people -> searchableText(text, people) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Whether photos are fingerprinted for searching by description. */
    val describePhotos: StateFlow<Boolean> = settings.describePhotos.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Turns searching by description on (and starts it) or off (forgetting the fingerprints). */
    fun setDescribePhotos(on: Boolean) {
        viewModelScope.launch { settings.setDescribePhotos(on) }
    }

    private val descriptionIndex = DescriptionIndex(app)
    private val _described = MutableStateFlow<Map<Long, ByteArray?>>(emptyMap())

    /** The photos fingerprinted for description search so far, by id (null for ones that couldn't be read). */
    val described: StateFlow<Map<Long, ByteArray?>> = _described

    private val _descriptionMatches = MutableStateFlow<Pair<String, Set<Long>>>("" to emptySet())

    /** The latest description search: its words, and the photos that match them best. */
    val descriptionMatches: StateFlow<Pair<String, Set<Long>>> = _descriptionMatches

    // Loaded the first time a description search is made, then kept while the app is open.
    private var textDescriber: TextDescriber? = null
    private var lastDescription: Pair<String, Boolean>? = null
    private var descriptionJob: Job? = null

    /**
     * Finds the photos best matching [query] as a description, in the background, into
     * [descriptionMatches]. Searches that are only dates, kinds or names are left out
     * (not [isDescription]).
     */
    fun searchDescriptions(query: String, isDescription: Boolean) {
        val words = query.trim()
        if (words to isDescription == lastDescription) return
        lastDescription = words to isDescription
        descriptionJob?.cancel()
        if (!isDescription || words.length < 3) {
            _descriptionMatches.value = words to emptySet()
            return
        }
        descriptionJob = viewModelScope.launch(Dispatchers.Default) {
            val fingerprints = _described.value.mapNotNull { (id, packed) -> packed?.let { id to it } }.toMap()
            if (fingerprints.isEmpty()) {
                _descriptionMatches.value = words to emptySet()
                return@launch
            }
            val query = withDescriber { it.describe(words) }
            _descriptionMatches.value = words to (query?.let { bestMatches(fingerprints, it).toSet() } ?: emptySet())
        }
    }

    private val describing = Mutex()
    private var cleared = false

    /**
     * Runs [work] with the text half of TinyCLIP, loading it the first time; null if it can't be
     * used. One at a time: a search and sorting into Things can want it at once, and would load it
     * twice, and it mustn't be closed while it's working.
     */
    private suspend fun <T> withDescriber(work: (TextDescriber) -> T): T? = describing.withLock {
        if (cleared) return null
        val describer = textDescriber ?: runCatching { Recognizers.textDescriber(getApplication()) }.getOrNull()?.also { textDescriber = it }
        describer?.let { runCatching { work(it) }.getOrNull() }
    }

    override fun onCleared() {
        // On its own, as waiting for a search to finish here would hold up the screen.
        CoroutineScope(Dispatchers.Default).launch {
            describing.withLock {
                cleared = true
                textDescriber?.close()
                textDescriber = null
            }
        }
    }

    // Each Thing's phrases as fingerprints. They only change when the app does, so they're kept in
    // a file, and the text model (30 MB) needn't be loaded for them each time Gallery opens.
    private var phraseFingerprints: Map<String, FloatArray>? = null

    private suspend fun thingPhrases(): Map<String, FloatArray>? = phraseFingerprints ?: run {
        val phrases = Thing.entries.flatMap { it.phrases } + OTHER_PHRASES
        val cache = PhraseCache(getApplication())
        val made = cache.load(phrases) ?: withDescriber { describer -> phrases.associateWith { describer.describe(it) } }?.also(cache::save)
        made.also { phraseFingerprints = it }
    }

    private val thingsFound: StateFlow<Pair<Map<Thing, List<Long>>, Boolean>> =
        combine(_described, describePhotos, indexesRead) { described, on, read -> (if (on) described else emptyMap()) to read }
            .debounce(1_000)
            .map { (described, read) ->
                val fingerprints = described.mapNotNull { (id, packed) -> packed?.let { id to it } }.toMap()
                val phrases = if (fingerprints.isEmpty()) null else thingPhrases()
                (if (phrases == null) emptyMap() else sortIntoThings(fingerprints, phrases)) to read
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap<Thing, List<Long>>() to false)

    /** Photos sorted into Things (documents, pets, food...), by their description fingerprints. */
    val things: StateFlow<Map<Thing, List<Long>>> = thingsFound.map { it.first }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Whether [things] has been worked out yet. */
    val thingsReady: StateFlow<Boolean> = thingsFound.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The Collections tab's tiles, in the order chosen. */
    val collectionOrder: StateFlow<List<CollectionTile>> = settings.collectionOrder
        .map { orderTiles(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, CollectionTile.entries)

    /** Shows the album [albumId] in the Photos grid, or keeps it out ([shown] false); it stays an album either way. */
    fun setAlbumInPhotos(albumId: Long, shown: Boolean) = updateAlbums { it.copy(hidden = if (shown) it.hidden - albumId else it.hidden + albumId) }

    /** Pins the album [albumId] to the top of the albums, after any pinned before it, or unpins it. */
    fun setAlbumPinned(albumId: Long, pinned: Boolean) =
        updateAlbums { it.copy(pinned = if (pinned) it.pinned - albumId + albumId else it.pinned - albumId) }

    /** Makes [photo] its album's cover. */
    fun setAlbumCover(photo: Media) = updateAlbums { it.copy(covers = it.covers + (photo.albumId to photo.id)) }

    /** Orders the albums by [sort] (after the pinned ones). */
    fun setAlbumSort(sort: AlbumSort) = updateAlbums { it.copy(sort = sort) }

    private fun updateAlbums(change: (AlbumPrefs) -> AlbumPrefs) {
        viewModelScope.launch { settings.updateAlbumPrefs(change) }
    }

    /** Whether the Photos grid stacks quick runs of shots. */
    val stackPhotos: StateFlow<Boolean> = settings.stackPhotos.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Turns stacking in the Photos grid on or off. */
    fun setStackPhotos(on: Boolean) {
        viewModelScope.launch { settings.setStackPhotos(on) }
    }

    /** Keeps [tiles] as the Collections tab's order. */
    fun setCollectionOrder(tiles: List<CollectionTile>) {
        viewModelScope.launch { settings.setCollectionOrder(tiles) }
    }

    /**
     * Whether to ask, once, to show notifications: some looking at photos is
     * turned on, and not asked before. Null until the settings are read.
     */
    val shouldAskNotifications: StateFlow<Boolean?> =
        combine(settings.askedNotifications, settings.readText, settings.findPeople, settings.describePhotos) { asked, text, faces, describe ->
            !asked && (text || faces || describe)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Notes that the notification question was asked. */
    fun askedNotifications() {
        viewModelScope.launch { settings.setAskedNotifications() }
    }

    /**
     * Applies a correction to People: [change] gets the current corrections and faces and returns
     * the new corrections and a result. The new corrections take effect at once and are saved in
     * the background; the result (usually the person's id, their key from now on) is returned.
     */
    private fun <T> editPeople(change: (PeopleEdits, Map<Long, FaceEntry>) -> Pair<PeopleEdits, T>): T {
        // A change before the saved corrections were read must not save over them.
        if (!editsLoaded) {
            _edits.value = peopleEditsStore.load()
            editsLoaded = true
        }
        val (edits, result) = change(_edits.value, _faces.value)
        _edits.value = edits
        viewModelScope.launch(Dispatchers.IO) { editSaving.withLock { peopleEditsStore.save(_edits.value) } }
        return result
    }

    /** Gives [person] a [name], or takes it away when blank. Returns their key from now on. */
    fun renamePerson(person: Person, name: String): String =
        editPeople { edits, faces -> app.roll.gallery.recognition.renamePerson(edits, faces, person, name) }

    /** The face [index] of photo [photoId], for tagging; null if it's gone. */
    private fun mark(photoId: Long, index: Int): FaceMark? = markOf(_faces.value, "$photoId#$index")

    /** Tags face [index] of photo [photoId] as [person]. */
    fun tagFace(photoId: Long, index: Int, person: Person) {
        val mark = mark(photoId, index) ?: return
        editPeople { edits, faces ->
            val (withId, id) = app.roll.gallery.recognition.ensureId(edits, faces, person)
            app.roll.gallery.recognition.tagFaces(withId, listOf(mark), id) to Unit
        }
    }

    /** Tags face [index] of photo [photoId] as someone new called [name]. */
    fun tagFaceAsNew(photoId: Long, index: Int, name: String) {
        val mark = mark(photoId, index) ?: return
        editPeople { edits, _ -> app.roll.gallery.recognition.tagAsNewPerson(edits, listOf(mark), name) }
    }

    /** Says face [index] of photo [photoId] isn't a person (a pet, a statue, a poster). */
    fun markNotAPerson(photoId: Long, index: Int) {
        val mark = mark(photoId, index) ?: return
        editPeople { edits, _ -> app.roll.gallery.recognition.markNotAPerson(edits, listOf(mark)) to Unit }
    }

    /** Takes back what was said about face [index] of photo [photoId], so it's grouped automatically again. */
    fun untagFace(photoId: Long, index: Int) {
        val mark = mark(photoId, index) ?: return
        editPeople { edits, _ -> app.roll.gallery.recognition.untagFaces(edits, listOf(mark)) to Unit }
    }

    /** Takes [person] out of [photoIds]: those faces aren't them. Returns their key from now on. */
    fun removeFromPerson(person: Person, photoIds: Set<Long>): String =
        editPeople { edits, faces -> app.roll.gallery.recognition.removeFromPerson(edits, faces, person, photoIds) }

    /**
     * Moves [person]'s faces in [photoIds] to [target], or to someone new called [newName] when
     * [target] is null. Returns [person]'s key from now on, or null if nothing of them is left.
     */
    fun moveToPerson(person: Person, photoIds: Set<Long>, target: Person?, newName: String): String? =
        editPeople { edits, faces -> app.roll.gallery.recognition.moveToPerson(edits, faces, person, photoIds, target, newName) }

    /** Joins [from] into [into], as one person. Returns [into]'s key from now on. */
    fun mergePeople(from: Person, into: Person): String =
        editPeople { edits, faces -> app.roll.gallery.recognition.mergePeople(edits, faces, from, into) }

    // Asks for the indexes to be read again; several at once become one.
    private val refreshAsked = Channel<Unit>(Channel.CONFLATED)
    private val textTail = textIndex.tail()
    private val faceTail = faceIndex.tail()
    private val descriptionTail = descriptionIndex.tail()

    // Whether a screen has wanted what the background work found. Until then it isn't read: it's
    // tens of megabytes in a big library, and the Photos tab has no use for it.
    private var recognitionWanted = false

    /** Reads what the background work has found, the first time a screen needs it; it's kept up to date after. */
    fun wantRecognition() {
        if (!recognitionWanted) refreshRecognition()
    }

    /** Re-reads what the background work has found (text, faces and names). */
    fun refreshRecognition() {
        recognitionWanted = true
        refreshAsked.trySend(Unit)
    }

    /** Takes in what has been added to the indexes since last time. Only run by one coroutine, as the tails need. */
    private suspend fun readIndexes() {
        val loadedEdits = if (editsLoaded) null else withContext(Dispatchers.IO) { peopleEditsStore.load() }
        val old = withContext(Dispatchers.IO) {
            var text = _textAsRead.value.toMutableMap()
            var lower = _photoText.value.toMutableMap()
            val textChanged = textTail.follow(onRestart = { text = HashMap(); lower = HashMap() }) { line ->
                parseIndexLine(line)?.let { entry ->
                    lower[entry.id] = foldCase(entry.text)
                    if (entry.text.isNotBlank()) text[entry.id] = entry.text else text.remove(entry.id)
                }
            }
            if (textChanged) {
                _textAsRead.value = text
                _photoText.value = lower
            }
            var faces = _faces.value.toMutableMap()
            if (faceTail.follow(onRestart = { faces = HashMap() }) { line -> parseFaceLine(line)?.let { faces[it.id] = it } }) {
                _faces.value = faces
            }
            var described = _described.value.toMutableMap()
            val describedChanged = descriptionTail.follow(onRestart = { described = HashMap() }) { line ->
                parseDescriptionLine(line)?.let { (id, _, packed) -> described[id] = packed }
            }
            if (describedChanged) _described.value = described
            peopleNames.load()
        }
        // On the main thread, like every other change to the corrections, so none is lost. The
        // file is read once; after that the corrections in memory are the newest.
        if (loadedEdits != null && !editsLoaded) {
            _edits.value = loadedEdits
            editsLoaded = true
        }
        // Names saved before tagging existed become tags once their faces can be found.
        val (edits, left) = migrateNames(_edits.value, _faces.value, old)
        if (left.size != old.size) {
            _edits.value = edits
            withContext(Dispatchers.IO) {
                editSaving.withLock { peopleEditsStore.save(_edits.value) }
                peopleNames.save(left)
            }
        }
        lastDescription = null
        indexesRead.value = true
    }

    // Goes up each time the user changes which photos Gallery may see.
    private val photosShared = MutableStateFlow(0)

    init {
        viewModelScope.launch { for (ask in refreshAsked) readIndexes() }
        // Keep the background work in step with the settings. The first time (the app
        // opening) a run already under way is left alone; after a change it starts over. When
        // more photos are shared with Gallery, a run is started if none is going.
        viewModelScope.launch {
            var last: List<Boolean>? = null
            combine(settings.readText, settings.findPeople, settings.describePhotos, settings.readTextOnlyCharging, photosShared) { text, faces, describe, charging, shared ->
                listOf(text, faces, describe, charging) to shared
            }.distinctUntilChanged().collect { (wanted, _) ->
                val (text, faces, describe, charging) = wanted
                withContext(Dispatchers.IO) { RecognitionWorker.schedule(app, text, faces, describe, charging, restart = last != null && last != wanted) }
                last = wanted
                if (recognitionWanted) refreshRecognition()
            }
        }
        // Re-read the indexes as the background work saves batches and finishes, so counts,
        // people and search stay current without leaving the screen. Batches come every few
        // seconds and working out people again takes a while, so it's done now and then; the
        // newest state is always the last one seen.
        viewModelScope.launch {
            val work = WorkManager.getInstance(app)
            RecognitionWorker.WORK_NAMES
                .map { name -> work.getWorkInfosForUniqueWorkFlow(name) }
                .merge()
                .map { infos -> infos.joinToString { "${it.id}:${it.state}:${it.progress}" } }
                .distinctUntilChanged()
                .conflate()
                .collect {
                    if (recognitionWanted) refreshRecognition()
                    delay(REFRESH_EVERY_MS)
                }
        }
        recoverEdits()
        viewModelScope.launch(Dispatchers.IO) {
            val running = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
            runCatching { clearLeftovers(app.cacheDir, System.currentTimeMillis() - running) }
        }
    }

    /** Finishes a save over an original that was cut short last time, once Gallery may see photos. */
    private fun recoverEdits() {
        val app = getApplication<Application>()
        if (app.photoAccess() == PhotoAccess.None) return
        viewModelScope.launch(Dispatchers.IO) { recovering.withLock { runCatching { EditBackups(app).recover() } } }
    }

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 4)

    /** Short messages for the user ("Copied 3 items"), shown as a snackbar, some with Undo. */
    val messages: SharedFlow<Message> = _messages
    private val accessChanged = MutableStateFlow(0)

    // The newest library whose photos' dates are still to be looked at (see [readDates]). One that
    // comes while an earlier one is being read waits its turn, so nothing added meanwhile is missed.
    private val datesAsked = Channel<Library>(Channel.CONFLATED)

    init {
        viewModelScope.launch(Dispatchers.IO) { for (library in datesAsked) readDates(library) }
    }

    private val lockedFolder = LockedFolder(app)
    private val lockedItems = MutableStateFlow<List<Media>>(emptyList())

    /** Every photo and video, the trash, and the Locked folder; null until the first load finishes. */
    val library: StateFlow<Library?> = accessChanged
        .flatMapLatest { contentChanges(app, MediaStore.AUTHORITY_URI) }
        // A camera burst or a big delete sends many change notices; reload once they settle.
        .debounce(300)
        .map { loadLibrary().also(datesAsked::trySend) }
        .flowOn(Dispatchers.IO)
        .combine(lockedItems) { library, locked -> library.copy(locked = locked) }
        .combine(settings.albumPrefs) { library, prefs -> library.copy(albumPrefs = prefs) }
        // Made here, off the main thread, so the screens find them ready.
        .onEach { library ->
            library.albums
            library.memories(LocalDate.now(), ZoneId.systemDefault())
            noteLibrary(library)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The library, asking again after a moment for as long as the media store doesn't answer. */
    private suspend fun loadLibrary(): Library {
        var wait = 500L
        while (true) {
            try {
                return source.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(10_000)
            }
        }
    }

    /** Reads the dates Android couldn't give for photos in [library], and loads it again if there were any. */
    private suspend fun readDates(library: Library) {
        val app = getApplication<Application>()
        val all = library.items + library.trash
        val waiting = PhotoDates.unread(app, all)
        if (waiting.isEmpty()) return
        val ids = all.mapTo(HashSet()) { it.id }
        var any = false
        for (some in waiting.chunked(500)) {
            currentCoroutineContext().ensureActive()
            if (PhotoDates.read(app, some)) any = true
            PhotoDates.save(app, ids)
        }
        if (any) accessChanged.update { it + 1 }
    }

    // Everything there last was, by id, and the folders kept out of Photos, to notice when
    // something a widget may be showing has gone.
    private var lastItems: Set<Long> = emptySet()
    private var lastHidden: Set<Long> = emptySet()

    /**
     * Notes what's in the library now, and redraws the widgets when something has gone (trashed, deleted, locked, or its folder
     * turned off; a photo frame can show an album that's already kept out of Photos). They
     * otherwise change every three hours, and would go on showing it until then.
     */
    private fun noteLibrary(library: Library) {
        val items = library.items.mapTo(HashSet(library.items.size * 2)) { it.id }
        inLibrary.value = items
        val hidden = library.albumPrefs.hidden
        val gone = lastItems.any { it !in items } || hidden.any { it !in lastHidden }
        lastItems = items
        lastHidden = hidden
        if (gone) PhotoWidget.refreshAll(getApplication())
    }

    private val _unlocked = MutableStateFlow(false)

    /** Whether the Locked folder has been opened with the screen lock since the app last left the screen. */
    val unlocked: StateFlow<Boolean> = _unlocked

    init {
        refreshLocked()
    }

    /** Re-reads the Locked folder's contents. */
    private fun refreshLocked() {
        viewModelScope.launch { lockedItems.value = withContext(Dispatchers.IO) { lockedFolder.list() } }
    }

    /** Marks the Locked folder open, after the screen lock was passed. */
    fun unlock() {
        _unlocked.value = true
    }

    /** Closes the Locked folder again; called whenever the app leaves the screen. */
    fun lock() {
        _unlocked.value = false
    }

    // Items being moved into or out of the Locked folder now, by id. Only used on the main thread.
    private val underWay = HashSet<Long>()

    private val _busy = MutableStateFlow<List<Int>>(emptyList())

    /** What's taking a while right now (a string resource), newest last, for the app to show. */
    val busy: StateFlow<List<Int>> = _busy

    /** Runs [work], with [what] in [busy] if it isn't done in a moment. */
    private suspend fun <T> showing(what: Int, work: suspend () -> T): T = coroutineScope {
        var shown = false
        val later = launch {
            delay(600)
            shown = true
            _busy.update { it + what }
        }
        try {
            work()
        } finally {
            later.cancel()
            if (shown) _busy.update { it - what }
        }
    }

    private val _lockQuestions = Channel<LockQuestion>(Channel.UNLIMITED)

    /**
     * Questions to put to the user about moves into the Locked folder, for the app's one
     * [LockQuestions] to show. Copying a big video in takes a while, and the screen it was
     * started from may be gone by the time there's something to ask.
     */
    val lockQuestions: Flow<LockQuestion> = _lockQuestions.receiveAsFlow()

    /**
     * Step one of moving [items] into the Locked folder: copies them in, then has Android asked
     * to delete the originals of the ones that copied ([lockQuestions]). Step two is
     * [finishLocking].
     */
    fun startLocking(items: List<Media>) {
        // Asked for again while a big one is still being copied, it would end up there twice.
        val fresh = items.filter { underWay.add(it.id) }
        if (fresh.isEmpty()) return
        viewModelScope.launch {
            val pairs = ArrayList<Pair<Media, Media>>()
            try {
                showing(R.string.locking) {
                    withContext(Dispatchers.IO) {
                        for (item in fresh) {
                            ensureActive()
                            lockedFolder.add(item)?.let { pairs += item to it }
                        }
                    }
                }
            } catch (e: CancellationException) {
                // The screens closed before anyone could be asked, so nothing moves after all.
                withContext(NonCancellable + Dispatchers.IO) { lockedFolder.settle(pairs.map { it.second }, deleted = false) }
                throw e
            }
            val copied = pairs.mapTo(HashSet()) { it.first.id }
            underWay -= fresh.map { it.id }.filter { it !in copied }.toSet()
            if (pairs.size < fresh.size) sayLockFailed(fresh.size - pairs.size)
            if (pairs.isEmpty()) return@launch
            lateinit var question: LockQuestion
            val requests = pairs.chunked(REQUEST_SIZE).map { some ->
                {
                    pendingLocks.asking(question)
                    // Only what's certainly in the Locked folder may be deleted outside it.
                    source.deleteRequest(some.filter { (_, copy) -> lockedFolder.has(copy) }.map { it.first })
                }
            }
            question = LockQuestion(pairs.map { it.second }, copied, requests)
            _lockQuestions.send(question)
        }
    }

    private suspend fun sayLockFailed(count: Int) =
        _messages.emit(Message(getApplication<Application>().resources.getQuantityString(R.plurals.lock_failed, count, count)))

    // The questions Android has been asked. Only used on the main thread.
    private val pendingLocks = PendingLocks<LockQuestion>()

    /** Notes that Gallery isn't in front any more, as while Android asks something (see [PendingLocks]). */
    fun leftFront() = pendingLocks.leftFront()

    private var interruptedSettled = false

    /**
     * Ends moves into the Locked folder whose answer got lost: the screen that asked can close
     * while Android's question is up, or the app be stopped. Called once Gallery has been in front
     * for a moment, by when an answer would have arrived. It mustn't be any sooner: Android's
     * question can outlive the app, and a copy removed while it's still up would be the only one
     * left if it's then agreed to. Nor does it touch a move whose question hasn't come up yet.
     */
    fun settleLocking() {
        pendingLocks.lost().forEach { finishLocking(it, deleted = false) }
        if (interruptedSettled) return
        interruptedSettled = true
        viewModelScope.launch {
            withContext(Dispatchers.IO) { lockedFolder.settleInterrupted() }
            refreshLocked()
        }
    }

    /**
     * Step two: if the user let Android delete the originals ([deleted]), the copies [question]
     * was about stay locked; if not, they're removed again, so nothing ends up in two places. Many
     * items are asked about in several goes, and some may have been agreed to before one was
     * refused, so a copy is only removed while its original is still there (see
     * [LockedFolder.settle]).
     */
    fun finishLocking(question: LockQuestion, deleted: Boolean) {
        pendingLocks.answered(question)
        question.over.complete()
        underWay -= question.originals
        viewModelScope.launch {
            val kept = withContext(Dispatchers.IO) { lockedFolder.settle(question.copies, deleted) }
            refreshLocked()
            if (deleted && kept.size < question.copies.size) sayLockFailed(question.copies.size - kept.size)
            if (kept.isNotEmpty()) {
                _messages.emit(
                    Message(
                        getApplication<Application>().resources.getQuantityString(R.plurals.locked_count, kept.size, kept.size),
                        Undo.Unlock(kept),
                    ),
                )
            }
        }
    }

    /** Moves [items] out of the Locked folder, back among the phone's photos. */
    fun unlockItems(items: List<Media>) {
        val fresh = items.filter { underWay.add(it.id) }
        if (fresh.isEmpty()) return
        viewModelScope.launch {
            val failed = showing(R.string.unlocking) {
                withContext(Dispatchers.IO) { fresh.count { !lockedFolder.restore(it) } }
            }
            underWay -= fresh.map { it.id }.toSet()
            refreshLocked()
            val res = getApplication<Application>().resources
            _messages.emit(
                Message(
                    if (failed == 0) res.getQuantityString(R.plurals.moved_out, fresh.size, fresh.size)
                    else res.getQuantityString(R.plurals.move_failed, failed, failed),
                ),
            )
        }
    }

    /** Deletes [items] from the Locked folder for good. */
    fun deleteLocked(items: List<Media>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { items.forEach(lockedFolder::delete) }
            refreshLocked()
        }
    }

    /** Reloads after the user grants (or changes) photo access. */
    fun onAccessChanged() {
        accessChanged.value++
        photosShared.value++
        recoverEdits()
    }

    /**
     * The requests to change [items] with [request], one for each [REQUEST_SIZE] of them: Android
     * refuses lists that are too long. Each is only made when it's its turn to be shown, because
     * making the next one cancels the one before.
     */
    private fun inTurns(items: List<Media>, request: (List<Media>) -> IntentSender): List<() -> IntentSender> =
        items.chunked(REQUEST_SIZE).map { some -> { request(some) } }

    /** See [MediaStoreSource.favoriteRequest]. */
    fun favoriteRequest(items: List<Media>, favorite: Boolean): List<() -> IntentSender> = inTurns(items) { source.favoriteRequest(it, favorite) }

    /** See [MediaStoreSource.trashRequest]. */
    fun trashRequest(items: List<Media>, trash: Boolean): List<() -> IntentSender> = inTurns(items) { source.trashRequest(it, trash) }

    /** See [MediaStoreSource.deleteRequest]. */
    fun deleteRequest(items: List<Media>): List<() -> IntentSender> = inTurns(items, source::deleteRequest)

    /** A request for write access to [items], needed before moving files Gallery didn't make. */
    fun writeRequest(items: List<Media>): List<() -> IntentSender> = inTurns(items, source::writeRequest)

    /** Copies [items] into the folder [path] in the background, then says how it went. */
    fun copy(items: List<Media>, path: String) = runAndReport(items, R.plurals.copied, R.plurals.copy_failed, busy = R.string.copying) { writer.copy(items, path) }

    /**
     * Moves [items] into the folder [path] in the background (after a write request), then says
     * how it went, with Undo putting each back where it was.
     */
    fun move(items: List<Media>, path: String) =
        runAndReport(items, R.plurals.moved, R.plurals.move_failed, Undo.MoveBack(items.associate { it.id to it.path }, items)) {
            writer.move(items, path)
        }

    /** Changes when [media] was taken to [millis] (after a write request), then says how it went. */
    fun setTakenAt(media: Media, millis: Long) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { getApplication<Application>().setTakenAt(media, millis) }
            tell(if (ok) R.string.date_changed else R.string.date_change_failed)
        }
    }

    /** Says [items] went to the trash, with Undo to bring them back. */
    fun trashed(items: List<Media>) {
        val res = getApplication<Application>().resources
        _messages.tryEmit(Message(res.getQuantityString(R.plurals.trashed, items.size, items.size), Undo.Untrash(items)))
    }

    /**
     * Carries out [undo] where no confirmation is needed: moving items back to their folders,
     * or out of the Locked folder again. Taking things out of the trash needs Android's
     * confirmation, so the screen does that with [trashRequest].
     */
    fun undo(undo: Undo) {
        when (undo) {
            is Undo.Untrash -> Unit
            is Undo.Unlock -> unlockItems(undo.items)
            is Undo.MoveBack -> viewModelScope.launch {
                val failures = withContext(Dispatchers.IO) {
                    // The items were moved, so their current entries are found by id.
                    val now = loadLibrary().items.associateBy { it.id }
                    undo.items.mapNotNull { now[it.id] }.groupBy { undo.paths[it.id] }
                        .entries.sumOf { (path, group) -> if (path == null) 0 else writer.move(group, path) }
                }
                if (failures > 0) _messages.emit(Message(getApplication<Application>().resources.getQuantityString(R.plurals.move_failed, failures, failures)))
            }
        }
    }

    /** Sets [media] as wallpaper ([which]: home, lock or both), then says whether it worked. */
    fun setWallpaper(media: Media, which: Int) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { writer.setWallpaper(media, which) }
            _messages.emit(Message(getApplication<Application>().getString(if (ok) R.string.wallpaper_set else R.string.wallpaper_failed)))
        }
    }

    /**
     * Runs [work] off the main thread and reports the count done ([done], with [undo] if given)
     * or failed ([failed]), and [busy] while it goes on.
     */
    private fun runAndReport(items: List<Media>, done: Int, failed: Int, undo: Undo? = null, busy: Int = R.string.moving, work: () -> Int) {
        viewModelScope.launch {
            val failures = showing(busy) { withContext(Dispatchers.IO) { work() } }
            val res = getApplication<Application>().resources
            _messages.emit(
                if (failures == 0) Message(res.getQuantityString(done, items.size, items.size), undo)
                else Message(res.getQuantityString(failed, failures, failures)),
            )
        }
    }

    /**
     * The duplicate finder's progress: how many photos have been looked at out of how many,
     * and the groups once it's done. Null before the first scan.
     */
    val duplicates: StateFlow<DuplicateScan?> get() = _duplicates
    private val _duplicates = MutableStateFlow<DuplicateScan?>(null)
    private var scanJob: Job? = null
    // Hashes by photo id, with the change time they were worked out for, so a second scan only
    // looks at new or edited photos. Kept in memory only.
    private val hashCache = HashMap<Long, Pair<Long, Long>>()

    // The same for checksums, which take reading a whole file.
    private val sumCache = HashMap<Long, Pair<Long, String>>()

    /** [fileChecksum], remembered. [onBlock] can stop it by throwing. */
    private fun checksum(media: Media, onBlock: () -> Unit): String? {
        synchronized(sumCache) { sumCache[media.id] }?.takeIf { it.first == media.modifiedAt }?.let { return it.second }
        return fileChecksum(getApplication<Application>().contentResolver, media, onBlock)
            ?.also { synchronized(sumCache) { sumCache[media.id] = media.modifiedAt to it } }
    }

    /**
     * Looks through every photo in [library] for duplicates, in the background. Starting again
     * while a scan is running restarts it; earlier hashes are reused.
     */
    fun scanDuplicates(library: Library) {
        scanJob?.cancel()
        scanJob = viewModelScope.launch(Dispatchers.Default) {
            val resolver = getApplication<Application>().contentResolver
            val photos = library.items.filter { !it.isVideo }
            val hashes = HashMap<Long, Long>(photos.size)
            photos.forEachIndexed { index, photo ->
                ensureActive()
                val cached = synchronized(hashCache) { hashCache[photo.id] }
                val hash = if (cached != null && cached.first == photo.modifiedAt) {
                    cached.second
                } else {
                    hashPhoto(resolver, photo)?.also { synchronized(hashCache) { hashCache[photo.id] = photo.modifiedAt to it } }
                }
                if (hash != null) hashes[photo.id] = hash
                if (index % 25 == 0) _duplicates.value = DuplicateScan(index, photos.size, _duplicates.value?.groups)
            }
            // Read from storage only if some look alike.
            val text by lazy { textIndex.load() }
            _duplicates.value = DuplicateScan(
                photos.size, photos.size,
                findDuplicates(photos, hashes, text = { text[it.id]?.text }) { checksum(it) { ensureActive() } },
            )
        }
    }

    private val renderer = EditRenderer(app)

    /** [media] at editing-preview size (see [EditRenderer.decodePreview]), or null if it can't be read. */
    suspend fun editPreview(media: Media): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { renderer.decodePreview(media) }.getOrNull()
    }

    /** What saving an edit over [media] would lose (see [EditRenderer.replacing]). */
    suspend fun replacing(media: Media): Replacing = withContext(Dispatchers.IO) { renderer.replacing(media) }

    /**
     * Saves [edits] of [media] in the background, over the original or as a copy, says how it
     * went, and calls [onSaved] with where it was saved, or null if it failed.
     */
    fun saveEdits(media: Media, edits: Edits, asCopy: Boolean, onSaved: (Uri?) -> Unit) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.Default) { renderer.save(media, edits, asCopy) }
            val saved = uri != null
            // Loads the library again once Android has looked the saved file over, in case its
            // change notice is slow, so the edit shows at once.
            if (saved) {
                launch {
                    kotlinx.coroutines.delay(700)
                    accessChanged.value++
                }
            }
            val app = getApplication<Application>()
            _messages.emit(Message(app.getString(if (!saved) R.string.edit_save_failed else if (asCopy) R.string.edit_saved_copy else R.string.edit_saved)))
            onSaved(uri)
        }
    }

    /** Shows [message] (a string resource, filled with [args]) over whichever screen is open. */
    fun tell(@androidx.annotation.StringRes message: Int, vararg args: Any) {
        _messages.tryEmit(Message(getApplication<Application>().getString(message, *args)))
    }

    private val creations = CreationWriter(app)
    /** How far making a video is (0 to 1), or null when nothing is being made (see [Making]). */
    val making: StateFlow<Float?> = Making.progress

    init {
        viewModelScope.launch { Making.finished.collect { tell(it) } }
    }

    /** Calls [onDone] with how [made] went, unless it's stopped or the screens are gone by then. */
    private fun whenMade(made: Deferred<Boolean>, onDone: (Boolean) -> Unit) {
        viewModelScope.launch { onDone(made.await()) }
    }

    /**
     * Draws and saves a collage of [photos] in [cells] (see [CreationWriter.drawCollage]), then
     * calls [onDone] with whether it was saved.
     */
    fun saveCollage(
        photos: List<Media>,
        cells: List<Cell>,
        shape: CollageShape,
        gap: Float,
        corners: Float,
        background: Int,
        onDone: (Boolean) -> Unit,
    ) {
        // Not by way of this, which may be gone by the time it's done.
        val creations = creations
        val app = getApplication<Application>()
        val made = Making.start(app, R.string.made_collage, keepGoing = false) {
            // Cancel pressed while it's drawn ends it here, before anything is saved.
            val bitmap = withContext(Dispatchers.Default) {
                runCatching { creations.drawCollage(photos, cells, shape, gap, corners, background) }.getOrNull()
            }
            bitmap != null && Making.keep(app) { creations.saveImage(bitmap, "Collage").also { bitmap.recycle() } }
        }
        whenMade(made, onDone)
    }

    /**
     * Makes a video of [shots] (see [makeVideo]) and saves it to Movies/Gallery named after
     * [prefix], reporting progress in [making]; [onDone] gets whether it was saved.
     */
    fun makeMovie(shots: List<Shot>, shape: VideoShape, fill: Boolean, music: Uri?, prefix: String, onDone: (Boolean) -> Unit) {
        val app = getApplication<Application>()
        val creations = creations
        val made = Making.start(app, R.string.made_video) {
            val file = makeVideo(app, shots, shape, fill, music) { Making.report(app, it) }
            file != null && Making.keep(app, file) { creations.saveVideo(it, prefix) }
        }
        whenMade(made, onDone)
    }

    /**
     * Saves [edits] of the video [media] as a new copy beside it, reporting progress in
     * [making]; [onDone] gets whether it was saved.
     */
    fun saveVideoEdits(media: Media, edits: VideoEdits, onDone: (Boolean) -> Unit) {
        val app = getApplication<Application>()
        val creations = creations
        val made = Making.start(app, R.string.edit_saved_copy) {
            val file = exportVideo(app, media, edits) { Making.report(app, it) }
            file != null && Making.keep(app, file) { creations.saveEditedVideo(it, media) }
        }
        whenMade(made, onDone)
    }

    /** Saves the frame of the video [media] at [positionMs] as a photo in Pictures/Gallery. */
    fun saveFrame(media: Media, positionMs: Long) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                videoFrame(getApplication(), media, positionMs)?.let { frame ->
                    creations.saveImage(frame, "Frame").also { frame.recycle() }
                }
            } != null
            tell(if (saved) R.string.frame_saved else R.string.made_failed)
        }
    }

    /** Stops making a video part way; nothing is saved. */
    fun cancelMaking() = Making.cancel()

    /** Where [media]'s motion video is, if it's a motion photo, read off the main thread. */
    suspend fun motionVideo(media: Media): MotionVideo? = withContext(Dispatchers.IO) {
        readMotionVideo(getApplication<Application>().contentResolver, media)
    }

    /** Camera details for [media]'s info sheet, read off the main thread. */
    suspend fun cameraDetails(media: Media): CameraDetails? = withContext(Dispatchers.IO) {
        readCameraDetails(getApplication<Application>().contentResolver, media)
    }
}

/**
 * Something to ask the user about a move into the Locked folder: [copies] are in it, and
 * [requests] have Android ask to delete their [originals] (by id), one after another. [over] completes once
 * it's been answered, or can't be any more.
 */
class LockQuestion(val copies: List<Media>, val originals: Set<Long>, val requests: List<() -> IntentSender>) {
    /** Completes when this is done with, so the next question can be asked. */
    val over: CompletableJob = Job()
}

/** Where the duplicate finder is up to: [done] of [total] photos, and the [groups] found, from the time before while it looks again. */
data class DuplicateScan(val done: Int, val total: Int, val groups: List<DuplicateGroup>?)

/** How often what the background work finds is taken in while it's running, in milliseconds. */
private const val REFRESH_EVERY_MS = 15_000L

/** How many items one change request holds. Well under what Android takes, and few people select more. */
private const val REQUEST_SIZE = 1000

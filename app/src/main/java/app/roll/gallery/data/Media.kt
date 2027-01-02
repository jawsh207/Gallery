package app.roll.gallery.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The app's view of one photo or video, as Android's shared media store describes it.
 * The app keeps no database of its own: every [Media] is read fresh from the store.
 */
data class Media(
    /** The store's row id; unique across photos and videos. */
    val id: Long,
    val isVideo: Boolean,
    val mimeType: String,
    /** When it was taken, in milliseconds since 1970; the file's change time if unknown. */
    val takenAt: Long,
    /** When the file last changed, in seconds; part of the thumbnail cache key. */
    val modifiedAt: Long,
    val width: Int,
    val height: Int,
    /** Video length in milliseconds; 0 for photos. */
    val durationMs: Long,
    /** The folder it sits in, which the app shows as an album. */
    val albumId: Long,
    val albumName: String,
    /** The folder path inside shared storage, e.g. "DCIM/Camera/". */
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val isFavorite: Boolean,
    val isTrashed: Boolean,
    /** For trashed items: when Android deletes it for good, in seconds; 0 otherwise. */
    val expiresAt: Long,
    /** Set for a file another app handed over (it isn't in the media store); null otherwise. */
    val externalUri: Uri? = null,
    /** When the file arrived on the phone, in seconds; 0 if unknown. */
    val addedAt: Long = 0,
    /**
     * Whether [takenAt] is the moment it was taken. False when only the day was known (from its name)
     * or nothing was, and it's when the file last changed (or now, for one another app handed over).
     */
    val timeKnown: Boolean = true,
) {
    /** Where to open the file, e.g. content://media/external/images/media/42. */
    val uri: Uri
        get() = externalUri ?: ContentUris.withAppendedId(
            if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            id,
        )
}

/**
 * Everything Gallery can show: the media store's items, split into the library and the trash,
 * plus the Locked folder's [locked] items (kept apart, and only shown once unlocked), and the
 * choices made about albums ([albumPrefs]).
 */
data class Library(
    val items: List<Media>,
    val trash: List<Media>,
    val locked: List<Media> = emptyList(),
    val albumPrefs: AlbumPrefs = AlbumPrefs(),
) {
    /** What the Photos grid shows: everything except folders kept out of it (still albums). */
    val timeline: List<Media> by lazy { if (albumPrefs.hidden.isEmpty()) items else items.filter { it.albumId !in albumPrefs.hidden } }

    /** The albums, as arranged in the Collections tab (see [buildAlbums]). */
    val albums: List<Album> by lazy { buildAlbums(items, albumPrefs) }

    @Volatile private var memoriesMade: Triple<LocalDate, ZoneId, List<Memory>>? = null

    /**
     * The memories for [today], from what the Photos tab shows (see [allMemories]). Worked out once
     * for each day and kept, so a card, the viewer it opens and the widget always agree, and
     * screens don't wait for it: the library is loaded with today's already made.
     */
    fun memories(today: LocalDate, zone: ZoneId): List<Memory> {
        memoriesMade?.let { (day, where, made) -> if (day == today && where == zone) return made }
        return allMemories(timeline, today, zone).also { memoriesMade = Triple(today, zone, it) }
    }

    /** One album's items, newest first. */
    fun album(albumId: Long): List<Media> = items.filter { it.albumId == albumId }

    /** Favorited items, newest first. */
    val favorites: List<Media> get() = items.filter { it.isFavorite }

    /** Videos only, newest first. */
    val videos: List<Media> get() = items.filter { it.isVideo }

    /** Screenshots and screen recordings from any screenshots folder, newest first. */
    val screenshots: List<Media> get() = items.filter { isScreenshotFolder(it.path) }

    /**
     * Everything that arrived on the phone in the last [RECENT_DAYS] days before [now] (in
     * seconds), whenever it was taken, most recently arrived first: new downloads and saved
     * photos as well as new shots.
     */
    fun recentlyAdded(now: Long = System.currentTimeMillis() / 1000): List<Media> =
        items.filter { it.addedAt >= now - RECENT_DAYS * 24 * 60 * 60 }.sortedByDescending { it.addedAt }
}

/** How far back Recently Added goes, in days. */
const val RECENT_DAYS = 30L

/** The places a set of photos can come from, so the viewer can page through the same set. */
sealed interface MediaSet {
    /** Every photo and video, as on the Photos tab. */
    data object All : MediaSet
    data object Favorites : MediaSet
    data object Videos : MediaSet
    data object Trash : MediaSet
    data object Locked : MediaSet
    data object Screenshots : MediaSet
    /** Whatever arrived on the phone lately, by when it arrived (see [Library.recentlyAdded]). */
    data object RecentlyAdded : MediaSet
    data class Album(val id: Long) : MediaSet
    /** Photos Gallery sorted into the Thing called [name] (documents, pets, food...). */
    data class Thing(val name: String) : MediaSet

    /** Today's memory named [key] (see [Memory.key] and [Library.memories]). */
    data class Memory(val key: String) : MediaSet
    /** The photos of one person, by the person's key. */
    data class Person(val key: String) : MediaSet
    /** The results of a search for [query] (see [searchMedia]). */
    data class Search(val query: String) : MediaSet
}

/**
 * The items of [set], newest first. [words], [locale], [zone] and [photoText] are only used by
 * searches, to read the query the way the search screen did, as is [descriptionMatches] (a
 * query's best description matches); [personPhotos] gives a person's photos by their key, and
 * [thingPhotos] a Thing's by its name.
 */
fun Library.itemsIn(
    set: MediaSet,
    words: SearchWords = SearchWords.ENGLISH,
    locale: Locale = Locale.getDefault(),
    zone: ZoneId = ZoneId.systemDefault(),
    photoText: (Long) -> String? = { null },
    personPhotos: (String) -> Set<Long> = { emptySet() },
    thingPhotos: (String) -> List<Long> = { emptyList() },
    descriptionMatches: (String) -> Set<Long> = { emptySet() },
): List<Media> = when (set) {
    MediaSet.All -> timeline
    MediaSet.Favorites -> favorites
    MediaSet.Videos -> videos
    MediaSet.Trash -> trash
    MediaSet.Locked -> locked
    MediaSet.Screenshots -> screenshots
    MediaSet.RecentlyAdded -> recentlyAdded()
    is MediaSet.Album -> album(set.id)
    is MediaSet.Search -> searchMedia(items, set.query, words, locale, zone, descriptionMatches(set.query), photoText)
    is MediaSet.Person -> personPhotos(set.key).let { ids -> items.filter { it.id in ids } }
    is MediaSet.Thing -> thingPhotos(set.name).toHashSet().let { ids -> items.filter { it.id in ids } }
    is MediaSet.Memory -> memories(LocalDate.now(zone), zone).firstOrNull { it.key == set.key }?.items.orEmpty()
}

package app.roll.gallery.data

import java.time.Month
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Words that search for a kind of item rather than text, in the phone's language. Kept apart
 * from the matching so it can be tested; the app fills it from its string resources.
 */
data class SearchWords(
    val videos: Set<String>,
    val photos: Set<String>,
    val favorites: Set<String>,
    val screenshots: Set<String>,
) {
    /** The English words, used by tests and as a fallback. */
    companion object {
        val ENGLISH = SearchWords(
            videos = setOf("video", "videos"),
            photos = setOf("photo", "photos", "picture", "pictures", "image", "images"),
            favorites = setOf("favorite", "favorites", "favourite", "favourites"),
            screenshots = setOf("screenshot", "screenshots"),
        )
    }
}

/**
 * [text] with its capitals made small, the same way whatever the phone's language, so that what's
 * searched and what's searched for always agree. Turkish has a small "ı" and a capital "İ"; both
 * count as a plain i here, or "İpek" or "Isabella" typed on a Turkish phone would find nobody.
 */
fun foldCase(text: String): String = text.replace('İ', 'i').replace('ı', 'i').lowercase(Locale.ROOT)

/**
 * The items in [items] matching every word of [query], plus any in [alsoMatching] (the best
 * matches from searching by description), in their original order. A word matches
 * when it is:
 * - a kind word from [words] ("videos", "favorites", "screenshots"),
 * - a year ("2024") or a month name in [locale] ("June", "jun"), matched against when the item
 *   was taken,
 * - or part of the file name, album name, folder path or file type ("png", "gif"), or of the
 *   text read in the photo ([photoText], through [foldCase], by id).
 *
 * Matching ignores case but not accents: "cafe" won't find "Café".
 */
fun searchMedia(
    items: List<Media>,
    query: String,
    words: SearchWords,
    locale: Locale,
    zone: ZoneId,
    alsoMatching: Set<Long> = emptySet(),
    photoText: (Long) -> String? = { null },
): List<Media> {
    val terms = foldCase(query.trim()).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return emptyList()
    val months = monthNames(locale)
    val matchers = terms.map { term -> termMatcher(term, words, months, zone, locale, photoText) }
    return items.filter { item -> item.id in alsoMatching || matchers.all { it(item) } }
}

/**
 * Whether [query] describes what's in a photo ("a black dog"), so it's worth searching by
 * description, rather than being only kind words, years and month names ("videos 2024"),
 * which description search would only muddle.
 */
fun isDescriptionQuery(query: String, words: SearchWords, locale: Locale): Boolean {
    val months = monthNames(locale)
    val kinds = words.videos + words.photos + words.favorites + words.screenshots
    return foldCase(query.trim()).split(Regex("\\s+")).filter { it.isNotEmpty() }.any { term ->
        term !in kinds && term !in months && !(term.length == 4 && term.toIntOrNull() in 1900..2999)
    }
}

/**
 * Whether [query] is the name of one of [albums], or of one of [people] (any of the words in a
 * person's name will do: "anna" for "Anna Smith"). Then it asks for those, and photos that merely
 * look like the word, such as flowers for someone called Rose, would be in the way.
 */
fun isName(query: String, albums: Collection<String>, people: Collection<String>, locale: Locale): Boolean {
    fun words(text: String) = foldCase(text.trim()).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val asked = words(query)
    return asked.isNotEmpty() && (albums.any { words(it) == asked } || people.any { words(it).containsAll(asked) })
}

/** How one search word is tested against an item. */
private fun termMatcher(
    term: String,
    words: SearchWords,
    months: Map<String, Month>,
    zone: ZoneId,
    locale: Locale,
    photoText: (Long) -> String?,
): (Media) -> Boolean {
    val text: (Media) -> Boolean = { item ->
        photoText(item.id)?.contains(term) == true ||
            foldCase(item.fileName).contains(term) ||
            foldCase(item.albumName).contains(term) ||
            foldCase(item.path).contains(term) ||
            foldCase(item.mimeType.substringAfter('/')) == term
    }
    val year = term.toIntOrNull()?.takeIf { term.length == 4 && it in 1900..2999 }
    val month = months[term]
    return when {
        term in words.videos -> { item -> item.isVideo }
        term in words.photos -> { item -> !item.isVideo }
        term in words.favorites -> { item -> item.isFavorite }
        term in words.screenshots -> { item -> isScreenshot(item) || text(item) }
        year != null -> { item -> item.day(zone).year == year || text(item) }
        month != null -> { item -> item.day(zone).month == month || text(item) }
        else -> text
    }
}

/** True for screenshots and screen recordings: items in one of their folders (see [isScreenshotFolder]). */
fun isScreenshot(media: Media): Boolean = isScreenshotFolder(media.path)

/** Every month's full and short name in [locale], lower-cased, to the month. */
fun monthNames(locale: Locale): Map<String, Month> = buildMap {
    for (month in Month.entries) {
        for (style in listOf(TextStyle.FULL, TextStyle.SHORT, TextStyle.FULL_STANDALONE, TextStyle.SHORT_STANDALONE)) {
            put(foldCase(month.getDisplayName(style, locale)).trimEnd('.'), month)
        }
    }
}

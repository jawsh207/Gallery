package app.roll.gallery.recognition

import android.content.Context
import java.io.File

/**
 * The fingerprints of the phrases photos are sorted into Things by, kept in the app's cache: the
 * model that makes them is slow to load, and always makes the same ones. Kept for one install of
 * the app only, since an update may bring another model.
 */
class PhraseCache(context: Context) {
    private val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    private val file = File(context.cacheDir, "thing_phrases.tsv")

    /** The fingerprints of [phrases], or null unless every one of them is there. */
    fun load(phrases: List<String>): Map<String, FloatArray>? =
        runCatching { parsePhrases(file.readText(), installed) }.getOrNull()?.takeIf { found -> phrases.all { it in found } }

    /** Keeps [fingerprints], by phrase. Failing to is harmless: they're made again next time. */
    fun save(fingerprints: Map<String, FloatArray>) {
        runCatching { file.writeText(formatPhrases(fingerprints, installed)) }
    }
}

/** [fingerprints] as text: the [installed] time they're for, then a line for each phrase. */
internal fun formatPhrases(fingerprints: Map<String, FloatArray>, installed: Long): String =
    "$installed\n" + fingerprints.entries.joinToString("") { (phrase, v) -> "$phrase\t${encodeEmbedding(v)}\n" }

/** What [formatPhrases] wrote, or null if it's for another [installed] time or damaged. */
internal fun parsePhrases(text: String, installed: Long): Map<String, FloatArray>? {
    val lines = text.trimEnd('\n').split('\n')
    if (lines.first() != installed.toString()) return null
    return lines.drop(1).associate { line ->
        val (phrase, fingerprint) = line.split('\t').takeIf { it.size == 2 } ?: return null
        phrase to (decodeEmbedding(fingerprint) ?: return null)
    }
}

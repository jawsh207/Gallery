package app.roll.gallery.data

/**
 * The questions Android has been asked about deleting the originals of photos moved into the
 * Locked folder, and which of them can't be answered any more. An answer can get lost (the screen
 * that asked may close), and the locked copies are then removed again if their originals are still
 * there. Doing that while the question is up, or about to come up, would be a disaster: agreeing
 * to it then deletes the only file left. So a question only counts as [lost] if Gallery has left
 * the front since it was last asked, which is what showing it does, and the caller only looks
 * once Gallery has been back in front for a moment.
 */
class PendingLocks<T> {
    // Each question, and whether Gallery has left the front since it was last asked.
    private val asked = LinkedHashMap<T, Boolean>()

    /** [question], or the next part of it, is about to be shown. */
    fun asking(question: T) {
        asked[question] = false
    }

    /** Gallery is no longer in front: what was asked so far is up now, or was. */
    fun leftFront() = asked.keys.toList().forEach { asked[it] = true }

    /** [question] was answered, or given up on. */
    fun answered(question: T) {
        asked.remove(question)
    }

    /** The questions no answer will come to, if Gallery has been back in front for a moment. */
    fun lost(): List<T> = asked.filterValues { it }.keys.toList()
}

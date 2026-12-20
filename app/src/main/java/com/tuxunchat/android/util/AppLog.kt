package com.tuxunchat.android.util

/**
 * §173.3: the app's first diagnostic log sink. Before this,
 * swallowed exceptions in the data layer had nowhere to go —
 * CrashGuard only records uncaught/background-handler crashes.
 *
 * Deliberately minimal and safe: an in-memory bounded ring of
 * "tag + exception class + truncated message". Callers must
 * never pass message plaintext, keys, passwords or tokens in
 * [tag]; the exception message is truncated and newlines are
 * flattened. Nothing leaves the device.
 */
object AppLog {
    private const val MAX_ENTRIES = 200
    private const val MAX_MESSAGE = 160

    private val entries = ArrayDeque<String>()

    @Synchronized
    fun record(tag: String, error: Throwable) {
        if (error is kotlinx.coroutines.CancellationException) return
        val message = (error.message ?: "")
            .replace('\n', ' ')
            .take(MAX_MESSAGE)
        entries.addLast("$tag ${error.javaClass.simpleName}: $message")
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList()

    @Synchronized
    fun clear() = entries.clear()
}

/**
 * §173.4: bounded set of message row ids that already rang a
 * notification, so a duplicate realtime delivery of the same
 * row does not ring twice. A genuinely new message in the
 * same conversation has a different id and still rings
 * (unlike setOnlyAlertOnce, which would swallow it).
 */
class AlertedIds(private val capacity: Int = 200) {
    private val ids = LinkedHashSet<String>()

    /** True the first time [id] is seen (and records it). */
    @Synchronized
    fun firstTime(id: String): Boolean {
        if (!ids.add(id)) return false
        while (ids.size > capacity) {
            val it = ids.iterator()
            it.next()
            it.remove()
        }
        return true
    }
}

package com.tuxunchat.android.util

/**
 * Turns a stored crash record into a plain-language summary
 * (design card §27.3). Pure parsing + classification: the About
 * page renders the result with localized strings, and unit tests
 * feed it the archived real-world records.
 *
 * Honesty rules: a screen is only named when a frame from our own
 * package can be mapped to one; an exception outside the mapping
 * table is UNKNOWN and the page says so instead of inventing a
 * cause.
 */
object CrashExplain {

    enum class Kind {
        UNBOUNDED_HEIGHT,
        REALTIME_RESUBSCRIBE,
        PERMISSION_DENIED,
        REQUEST_CODE_LIMIT,
        NULL_POINTER,
        CLASS_CAST,
        OUT_OF_MEMORY,
        STACK_OVERFLOW,
        ILLEGAL_STATE,
        ILLEGAL_ARGUMENT,
        UNKNOWN
    }

    enum class Screen {
        MOMENTS, SCAN, CHAT, GROUP, CALL, CONTACTS, ME, MAIN, OTHER, NONE
    }

    data class Result(
        /** "2026-12-01 22:10:38" shape, or null when the record has no time line. */
        val timeText: String?,
        val versionText: String?,
        val threadName: String?,
        /** Outermost exception class (fully qualified), when found. */
        val exceptionClass: String?,
        val kind: Kind,
        val screen: Screen,
        /** Simple class name when [screen] is OTHER, else null. */
        val screenRaw: String?
    )

    private const val OWN_PACKAGE = "com.tuxunchat.android."

    fun explain(record: String): Result {
        val lines = record.lines()
        val timeRaw = headerValue(lines, "time: ")
        val version = headerValue(lines, "app: ")
        val thread = headerValue(lines, "thread: ")

        // The exception chain: the first exception line plus every
        // "Caused by:" line. Classification reads the whole chain —
        // the telling exception is not always the outermost one.
        val exceptionLines = lines.filter { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("at ") ||
                line.startsWith(" ") || line.startsWith("\t")
            ) {
                false
            } else if (trimmed.startsWith("Caused by: ")) {
                EXCEPTION_LINE.matches(trimmed.removePrefix("Caused by: "))
            } else {
                EXCEPTION_LINE.matches(trimmed)
            }
        }
        val chainText = exceptionLines.joinToString("\n")
        val exceptionClass = exceptionLines.firstOrNull()
            ?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() }

        val (screen, screenRaw) = locateScreen(lines)
        return Result(
            timeText = timeRaw?.let { humanTime(it) },
            versionText = version,
            threadName = thread,
            exceptionClass = exceptionClass,
            kind = classify(chainText, exceptionClass),
            screen = screen,
            screenRaw = screenRaw
        )
    }

    private val EXCEPTION_LINE =
        Regex("""^[\w.$]+(Exception|Error|Throwable)(: .*)?$""")

    private fun headerValue(lines: List<String>, prefix: String): String? =
        lines.firstOrNull { it.startsWith(prefix) }
            ?.removePrefix(prefix)?.trim()?.takeIf { it.isNotEmpty() }

    /** "2026-12-01T22:10:38.537+08:00" -> "2026-12-01 22:10:38". */
    private fun humanTime(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length >= 19 && trimmed[10] == 'T') {
            trimmed.substring(0, 19).replace('T', ' ')
        } else {
            trimmed
        }
    }

    private fun classify(chainText: String, exceptionClass: String?): Kind = when {
        chainText.contains("postgresChangeFlow") -> Kind.REALTIME_RESUBSCRIBE
        chainText.contains("infinity maximum height") -> Kind.UNBOUNDED_HEIGHT
        chainText.contains("SecurityException") -> Kind.PERMISSION_DENIED
        chainText.contains("lower 16 bits for requestCode") -> Kind.REQUEST_CODE_LIMIT
        chainText.contains("OutOfMemoryError") -> Kind.OUT_OF_MEMORY
        chainText.contains("StackOverflowError") -> Kind.STACK_OVERFLOW
        chainText.contains("NullPointerException") -> Kind.NULL_POINTER
        chainText.contains("ClassCastException") -> Kind.CLASS_CAST
        exceptionClass?.endsWith("IllegalStateException") == true -> Kind.ILLEGAL_STATE
        exceptionClass?.endsWith("IllegalArgumentException") == true -> Kind.ILLEGAL_ARGUMENT
        else -> Kind.UNKNOWN
    }

    /**
     * The first frame from our own package decides where it
     * happened. Release frames can be obfuscated or missing (and
     * system frames are not ours) — then the answer is NONE and
     * the page does not guess.
     */
    private fun locateScreen(lines: List<String>): Pair<Screen, String?> {
        for (line in lines) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("at ")) continue
            val target = trimmed.removePrefix("at ").substringBefore('(').trim()
            if (!target.startsWith(OWN_PACKAGE)) continue
            val classPart = target.removeSuffix(
                "." + target.substringAfterLast('.')
            )
            val simple = classPart.substringAfterLast('.')
            val screen = when {
                simple.contains("Moments") -> Screen.MOMENTS
                simple.contains("Scan") -> Screen.SCAN
                simple.contains("Group") -> Screen.GROUP
                simple.contains("Chat") -> Screen.CHAT
                simple.contains("Call") -> Screen.CALL
                simple.contains("Contacts") || simple.contains("Friend") ||
                    simple.contains("Broadcast") || simple.contains("Tag") ->
                    Screen.CONTACTS
                simple.contains("MainActivity") || simple.contains("MainScreen") ->
                    Screen.MAIN
                simple.contains("Me") || simple.contains("Settings") ||
                    simple.contains("Admin") || simple.contains("About") ->
                    Screen.ME
                else -> Screen.OTHER
            }
            return screen to if (screen == Screen.OTHER) simple else null
        }
        return Screen.NONE to null
    }
}
